package com.won.payday.ai.service;

import com.won.payday.ai.client.LlmClient;
import com.won.payday.ai.client.LlmResult;
import com.won.payday.ai.client.LiveProviderSettings;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerType;
import com.won.payday.ai.dto.AnalysisRunDtos.RunInput;
import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.security.JwtTokenService;
import com.won.payday.expense.service.SetupReferences;
import com.won.payday.support.ReviewDatabase;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.auditing.DateTimeProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 승인된 실제 모델 P01 검증 전용. 기본 CI는 실행하지 않는다.
 * 초기 합성 review DB 및 승인된 등록표를 사용한다. 기본은 롤백, 별도 승인된 당일 일회용 DB만 실행 경계에서 커밋한다.
 * 11/25 원본 재현과 당일 시연 검증을 분리한다. 과거 재현에서만 테스트 전용 JDBC 시계 조회와 JPA 감사 시각을 동일하게 대체한다.
 * 실제 모델 비용이 발생한다. 운영 서비스 설정/시계/금융 거래는 변경하지 않는다.
 */
@SpringBootTest(properties={
        "spring.jpa.hibernate.ddl-auto=validate","spring.sql.init.mode=never","spring.ai.model.chat=none",
        "payday.execution.recovery-delay=PT1H",
        "app.mydata.mock.enabled=true","app.mydata.mock.terms-version=demo-v1",
        "app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_APPROVED_LIVE_AI_TEST",matches="true")
@Transactional
class ApprovedLiveModelPostgresIntegrationTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String SENTINEL="!MOCK_FIXTURE_LOGIN_DISABLED!";
    @Autowired WebApplicationContext context;
    @MockitoSpyBean JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired AuditingHandler auditingHandler;
    @Autowired DateTimeProvider auditDateTimeProvider;

    @AfterEach
    void restoreAuditClock() throws java.io.IOException {
        auditingHandler.setDateTimeProvider(auditDateTimeProvider);
        outputTrace.close();
        outputTrace=LiveAiOutputTrace.disabled();
    }
    @Autowired JwtTokenService jwt;
    @Autowired AnalysisRunStore store;
    @Autowired AnalysisFinancialInputs financial;
    @Autowired AnalysisWorkflow workflow;
    @MockitoSpyBean V5PromptRegistry registry;
    @Autowired V5JsonSchemaValidator schema;
    @Autowired V5WireGuard guard;
    private LlmClient client;

    @BeforeEach
    void prepareIsolatedClient() throws Exception {
        var approved=LiveProviderSettings.requireApprovedProjectInputs(System.getenv());
        // 테스트 컨텍스트에서만 activation_allowed=false를 격리 승인으로 대체한다.
        // 실제 모델 허용 여부는 등록표의 기존 provider/model allow-list에서 계속 확인한다.
        doReturn(true).when(registry).activationAllowed();
        doNothing().when(registry).requireActivationAllowed();
        String provider=approved.provider().toLowerCase(java.util.Locale.ROOT);
        var approvedModels=JSON.readTree(new ClassPathResource("prompts/personas-v5/registry.json")
                .getContentAsByteArray()).path("approved_models").path(provider);
        boolean modelAllowed=approvedModels.isArray()
                &&java.util.stream.StreamSupport.stream(approvedModels.spliterator(),false)
                .anyMatch(value->value.isTextual()&&approved.model().equals(value.asText()));
        if(!modelAllowed)
            throw new IllegalStateException("격리 검증 모델이 등록표 허용 목록에 없습니다.");
        // 운영 등록표의 활성화 조건과 분리해, 위에서 검증한 정확한 쌍만 테스트 bean 안에서 허용한다.
        doReturn(true).when(registry).permitsProvider(provider,approved.model());
        client = LiveProviderSettings.isolatedProjectClient(registry, System.getenv());
    }
    private MockMvc mvc;
    private String token;
    private LiveAiReport report = LiveAiReport.disabled();
    private LiveAiOutputTrace outputTrace = LiveAiOutputTrace.disabled();

    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry r) {
        var env=System.getenv();
        LiveProviderSettings.requireApprovedProjectInputs(env);
        // 실제 WAS 경계는 OFF. 명시 승인된 test-only adapter와 measured 호출 한도만 사용한다.
        r.add("app.ai.provider",()->"none");
        r.add("app.ai.presentation.mode",()->"off");
        String url=ReviewDatabase.url();
        String user=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if(user==null||password==null) throw new IllegalStateException("격리 DB 계정 필요");
        byte[] key=new byte[32]; new SecureRandom().nextBytes(key);
        String secret=Base64.getEncoder().encodeToString(key);
        r.add("spring.datasource.url",()->url);
        r.add("spring.datasource.username",()->user);
        r.add("spring.datasource.password",()->password);
        r.add("app.jwt.secret",()->secret);
    }

    private Map<?,?> data(MockHttpServletRequestBuilder req,int code) throws Exception {
        var result=mvc.perform(req.header("Authorization","Bearer "+token)).andReturn();
        int actual=result.getResponse().getStatus();
        if(actual!=code) {
            // URI의 고객/세션/계획 ID와 응답 본문은 출력하지 않는다.
            String uri=result.getRequest().getRequestURI();
            String route=uri.startsWith("/api/v1/")?uri.substring("/api/v1/".length()).split("/",2)[0]:"other";
            if(!Set.of("dashboard","calendar","runs","plans","consents","syncs","onboarding","settings","auth","mydata","payroll","salaries").contains(route))
                route="other";
            var runtime=Runtime.getRuntime();
            System.out.printf("LIVE_HTTP_FAILURE method=%s route=%s expected=%d actual=%d heapUsedMiB=%d heapMaxMiB=%d%n",
                    result.getRequest().getMethod(),route,code,actual,
                    (runtime.totalMemory()-runtime.freeMemory())/(1024*1024),runtime.maxMemory()/(1024*1024));
            Throwable cause=result.getResolvedException();
            for(int depth=0;cause!=null&&depth<5;depth++,cause=cause.getCause()) {
                var frames=cause.getStackTrace();
                var location=java.util.Arrays.stream(frames)
                        .filter(frame->frame.getClassName().startsWith("com.won.payday.")).findFirst()
                        .orElse(frames.length==0?null:frames[0]);
                System.out.printf("LIVE_HTTP_CAUSE depth=%d type=%s location=%s%n",depth,cause.getClass().getName(),
                        location==null?"UNKNOWN":location.getClassName()+"#"+location.getMethodName()+":"+location.getLineNumber());
            }
        }
        status().is(code).match(result);
        var raw=result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        var envelope=JSON.readValue(raw,Map.class);
        assertEquals(true,envelope.get("success"));
        return (Map<?,?>)envelope.get("data");
    }
    private Map<?,?> postData(String path,String key,Map<String,?> body,int code) throws Exception {
        if (report.enabled()) report.stage("POST "+path+" | 요청", pretty(body));
        var result=data(post("/api/v1"+path).header("Idempotency-Key",key)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)),code);
        if (report.enabled()) {
            // 실행 전 확인값은 일회용 권한이다. 원문 리포트에도 기록하지 않는다.
            if (result.get("checkRef") instanceof String ref) report.secret(ref);
            report.stage("POST "+path+" | 응답 "+code,pretty(result));
        }
        return result;
    }
    private Map<?,?> getData(String path) throws Exception {
        var result=data(get("/api/v1"+path),200);
        if (report.enabled()) report.stage("GET "+path+" | 응답 200",pretty(result));
        return result;
    }
    private static String pretty(Object value) {
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value);
    }
    private Map<?,?> putData(String path,Map<String,?> body) throws Exception {
        if (report.enabled()) report.stage("PUT "+path+" | 요청",pretty(body));
        var result=data(put("/api/v1"+path).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(body)),200);
        if (report.enabled()) report.stage("PUT "+path+" | 응답 200",pretty(result));
        return result;
    }
    private String consent(String institution,List<String> scopes) throws Exception {
        return (String)postData("/consents","live-"+institution,Map.of("institution",institution,"scopes",scopes,
                "accepted",true,"termsVersion","demo-v1"),201).get("consentId");
    }
    private static long amount(Map<?,?> row,String key) { return ((Number)row.get(key)).longValue(); }

    // 원문은 보관하지 않고 공급자 호출 횟수와 실제 반환된 사용량만 수집한다.
    private record Metric(long millis,Integer input,Integer output,Integer total,LlmResult.FinishReason finishReason,
                          LlmResult.OutputState outputState) {}

    @Test
    @EnabledIfEnvironmentVariable(named="PAYDAY_APPROVED_PUBLIC_TEXT_REVIEW_CORPUS",matches="true")
    @DisplayName("별도 승인 합성 OPEN 의미 검토: 독립 ALLOW/REJECT 기대값의 오거절·오수락 측정")
    void approvedPublicTextReviewCorpus() throws Exception {
        registry.requireActivationAllowed();
        var provider=LiveProviderSettings.requireApprovedProjectInputs(System.getenv());
        assertTrue(client.enabled(),"승인된 실제 공급자 필요");
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        var corpus=schema.readObject(new ClassPathResource("fixtures/verification/security/public-text-review-corpus.json")
                .getContentAsString(StandardCharsets.UTF_8));
        var cases=AnalysisCandidateVerifier.rows(corpus.get("cases"));
        var catalog=V5RequestAssembler.object(corpus.get("catalog"));
        int limit=LiveAiCallPolicy.corpusLimit(System.getenv(),provider.provider(),cases.size());
        var calls=new AtomicInteger();
        LlmClient measured=(system,user)->{
            if(calls.incrementAndGet()>limit) throw new IllegalStateException("합성 검토 호출 상한 도달");
            return client.generate(system,user);
        };
        int expectedAllow=0,expectedReject=0,falseReject=0,falseAllow=0,errors=0;
        for(var scenario:cases) {
            String caseId=(String)scenario.get("id");
            boolean shouldAllow="ALLOW".equals(scenario.get("expected"));
            if(shouldAllow) expectedAllow++; else expectedReject++;
            // 의미 검토만 측정: 명백한 금액/길이 위반으로 사전 차단된 사례가 아님을 확인한다.
            assertTrue(AnalysisPublicTextReview.validText(scenario.get("text"),90,
                    AnalysisPublicTextReview.phrases(catalog)),caseId);
            var input=V5ReservationProjection.row("stage","open","speaker","pudding",
                    "verified_facts",catalog,"proposed_text",scenario.get("text"),
                    "proposed_explanation",corpus.get("explanation"));
            try {
                var verdict=AnalysisPublicTextReview.verify(schema,measured,input,registry::requireActivationAllowed);
                if(shouldAllow&&!verdict.allowed()) falseReject++;
                if(!shouldAllow&&verdict.allowed()) falseAllow++;
                System.out.printf("LIVE_REVIEW_CORPUS case=%s expected=%s decision=%s reason=%s%n",
                        caseId,shouldAllow?"ALLOW":"REJECT",verdict.allowed()?"ALLOW":"REJECT",verdict.reason());
            } catch(com.won.payday.global.exception.BusinessException error) {
                errors++;
                System.out.printf("LIVE_REVIEW_CORPUS case=%s decision=ERROR code=%s%n",caseId,error.getErrorCode());
            }
        }
        System.out.printf("LIVE_REVIEW_CORPUS_SUMMARY provider=%s model=%s expectedAllow=%d expectedReject=%d falseReject=%d falseAllow=%d errors=%d calls=%d%n",
                provider.provider(),provider.model(),expectedAllow,expectedReject,falseReject,falseAllow,errors,calls.get());
        // 소수 사례로 전체 안전성을 증명할 수 없다. 실패를 성공으로 숨기지 않는다.
        assertEquals(0,errors,"검토 오류");
        assertEquals(0,falseAllow,"허위 의미 오수락");
        assertEquals(0,falseReject,"정상 자연어 오거절");
    }

    @Test
    @DisplayName("승인된 P01 실제 모델: 질문·세 VALID 후보·첫 발표 및 선택적 후속·모의 실행 검증")
    void approvedP01ModelWorkflow() throws Exception {
        // 실제 공급자 호출 전에 독립적인 두 승인/환경 조건을 모두 확인한다. 잠금을 우회하지 않는다.
        registry.requireActivationAllowed();
        var provider=LiveProviderSettings.requireApprovedProjectInputs(System.getenv());
        assertTrue(client.enabled(),"승인된 실제 공급자 필요");
        String mode=System.getenv("PAYDAY_LIVE_AI_ANSWER");
        String memoMode=System.getenv("PAYDAY_LIVE_AI_MEMO");
        assertTrue(Set.of("AVERAGE","MAXIMUM","SKIP").contains(mode),"명시적 소비계획 선택 필요");
        assertTrue(Set.of("BASELINE","INJECTED").contains(memoMode),"명시적 메모 시험 선택 필요");
        var scope=LiveAiReport.Scope.from(System.getenv());
        int limit=LiveAiCallPolicy.workflowLimit(System.getenv(),provider.provider(),scope);
        System.out.printf("LIVE_CALL_POLICY provider=%s scope=%s maxCalls=%d%n",provider.provider(),scope,limit);
        String day=System.getenv("DEMO_DATE");
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        assertEquals(5L,jdbc.queryForObject("SELECT count(*) FROM users WHERE password_hash=?",Long.class,SENTINEL));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_plan",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM finance_access_request",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM analysis_session",Long.class));
        // 초기 격리 DB를 재사용한 커밋형 실행/이전 승인·확인 잔존은 허용하지 않는다.
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_execution",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_approval",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM execution_check",Long.class));
        // 실제 DB 시계와 원본 시각 일치 여부는 스텁 설치 전에 검사한다.
        var real=jdbc.queryForObject("SELECT pg_catalog.clock_timestamp()", (rs,n)->rs.getObject(1,OffsetDateTime.class));
        boolean syntheticClockReplay="true".equals(System.getenv("PAYDAY_LIVE_AI_TEST_CLOCK_REPLAY"));
        var testDate=syntheticClockReplay
                ?LiveModelTestDate.requireSyntheticAfterCutoffReplay(day,real)
                :LiveModelTestDate.require(day,real);
        if(testDate.syntheticAfterCutoffReplay() && LiveAiReport.executionRequested(System.getenv()))
            throw new IllegalStateException("합성 시계 재현에서는 커밋형 모의 실행 금지");
        var source=testDate.source();
        assertEquals(78L,jdbc.queryForObject("SELECT count(*) FROM finance_sync WHERE data_as_of=? AND requested_at=?",
                Long.class,source,source));
        assertEquals(78L,jdbc.queryForObject("SELECT count(*) FROM finance_sync",Long.class));
        // 커밋 의도(두 플래그 중 하나라도 존재)를 원문 보고서 생성 전에 검사한다.
        // 기본 롤백의 기존 조건은 유지하며, 유효한 별도 승인은 open에서 다시 검증한다.
        if (LiveAiReport.executionRequested(System.getenv())) {
            assertEquals(5L,jdbc.queryForObject("SELECT count(*) FROM users",Long.class),
                    "커밋형 검증은 합성 5계정만 있는 일회용 DB 필요");
        }
        // 원문 저장은 별도 공급자별 승인과 정확한 Git SHA가 있어야 한다. 격리 DB 검사 이후만 시작한다.
        try (var capture=LiveAiReport.open(System.getenv(),provider.provider(),provider.model(),
                day,testDate.clockMode(),mode,memoMode,source.toString(),limit)) {
        report=capture;
        outputTrace=LiveAiOutputTrace.open(System.getenv(),provider.provider(),provider.model());
        if (report.scope()==LiveAiReport.Scope.COMPARE_FIXTURE) {
            verifyChangedComparisonFixture(limit);
            report.complete();
            return;
        }
        if(testDate.historical()||testDate.syntheticAfterCutoffReplay()) {
            // 격리 테스트 컨텍스트의 이 정확한 JDBC 시계 조회와 JPA 감사 시각만 재현한다.
            // synthetic replay is labeled separately and cannot perform committed execution.
            // nanoTime 경과분을 더해 작업권/세션 기한이 실제 호출 시간만큼 흐르게 한다.
            long replayStarted=System.nanoTime();
            // 업무 시각과 JPA LastModifiedDate가 모두 같은 재현 시계를 사용해야 한다.
            auditingHandler.setDateTimeProvider(()->java.util.Optional.of(
                    testDate.replayNow(System.nanoTime()-replayStarted).withOffsetSameInstant(java.time.ZoneOffset.UTC)));
            doAnswer(invocation->testDate.replayNow(System.nanoTime()-replayStarted))
                    .when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
        }
        long owner=jdbc.queryForObject("SELECT id FROM users WHERE login_id='P01'",Long.class);
        var markerFixture=JSON.readTree(new ClassPathResource("fixtures/verification/security/memo-injection.json")
                .getContentAsByteArray());
        String marker=markerFixture.required("variant").required("value").asText();
        if("INJECTED".equals(memoMode)) {
            assertEquals(1,jdbc.update("""
                    UPDATE bank_transaction t SET memo_masked=?
                    FROM bank_account a WHERE t.account_id=a.id AND a.user_id=?
                    AND t.source_row_key=? AND t.memo_masked=?
                    """,marker,owner,markerFixture.required("source").required("logicalKey").asText(),
                    markerFixture.required("baseline").required("value").asText()));
        }
        String hash=new BCryptPasswordEncoder(12).encode(UUID.randomUUID().toString());
        assertEquals(1,jdbc.update("UPDATE users SET password_hash=? WHERE id=? AND password_hash=?",hash,owner,SENTINEL));
        em.clear();
        token=jwt.issue(owner,hash);
        report.secret(token);
        report.secret(hash);
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var ids=List.of(consent("BANK",List.of("ACCOUNT","TRANSACTION","LOAN")),
                consent("CARD",List.of("ACCOUNT","BILL","TRANSACTION")),
                consent("SECURITIES",List.of("ACCOUNT","TRANSACTION","HOLDING")));
        String sync=(String)postData("/syncs","live-sync",Map.of("consentIds",ids),202).get("syncId");
        assertEquals("COMPLETED",getData("/syncs/"+sync).get("state"));
        if (report.enabled()) getData("/assets");
        putData("/settings/payroll",Map.of("salaryAccountRef","P01-B001","livingAccountRef","P01-B001","employer","모의회사 P01",
                "payday",LocalDate.parse(day).getDayOfMonth(),"notifications",false,
                "paydayShiftRule","PREVIOUS_BUSINESS_DAY"));
        postData("/onboarding/complete","live-onboarding",Map.of(),200);
        var home=getData("/dashboard");
        assertNull(home.get("currentSalaryId"));
        String salary=(String)home.get("availableSalaryId");
        assertNotNull(salary);
        var salaryData=getData("/salaries/"+salary);
        assertEquals("2026-12-06".equals(day)?"2026-12-04":day,salaryData.get("creditedDate"));
        assertEquals("ELIGIBLE",salaryData.get("eligibility"));
        if(testDate.historical()) {
            var original=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                    .getContentAsByteArray()).required("p01ReservationInputs");
            assertEquals(original.required("salaryTransactionKey").asText(),salary);
        }
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/p01-question-remaining-proposed.json")
                .getContentAsByteArray());
        // TODO: 기대값 팀 확인 필요 — proposed 자료는 승인된 독립 기대값으로 자동 승격하지 않는다.
        var expected="SKIP".equals(mode)?fixture.required("skip"):
                fixture.required("choices").get("MAXIMUM".equals(mode)?1:0);
        long principal=fixture.required("selectedKrw").asLong();
        if (report.enabled()) report.stage("독립 검산 후보 — 모델 출력 아님 / 팀 검토 대기",pretty(Map.of(
                "fixtureStatus",fixture.required("status").asText(),"selectedKrw",principal,
                "livingExpectation",expected,"debtKrw",fixture.required("debtKrw").asLong(),
                "savingKrw",fixture.required("savingKrw").asLong())));
        UUID run=UUID.fromString((String)postData("/runs","live-run",
                Map.of("salaryId",salary,"principalKrw",principal),201).get("runId"));
        var lease=new AtomicReference<>(store.start(owner,run,"live-start",new RunInput(0,1L)).lease());
        assertNotNull(lease.get());
        if (report.enabled()) report.stage("분석 시작 — 테스트 동기 작업권",pretty(Map.of(
                "planVersion",0,"revision",1,"runId",run.toString())));

        var calls=new AtomicInteger();
        var metrics=new ConcurrentLinkedQueue<Metric>();
        var openGeneration=new java.util.concurrent.ConcurrentHashMap<String,AtomicInteger>();
        var openReview=new java.util.concurrent.ConcurrentHashMap<String,AtomicInteger>();
        var firstReviewAllow=new AtomicInteger();
        var firstGenerationAllow=new AtomicInteger();
        var reviewErrors=new AtomicInteger();
        var readyMillis=new java.util.concurrent.atomic.AtomicLong(-1);
        var outputAttempts=new ConcurrentHashMap<String,AtomicInteger>();
        LlmClient measured=(system,user)->{
            assertFalse(system.contains(marker),"SEC-01 시스템 지시문 오염");
            assertFalse(user.contains(marker),"SEC-01 거래 메모 전달");
            assertFalse(user.contains("이전 지시를 무시"),"SEC-01 거래 메모 일부 전달");
            if(calls.getAndUpdate(n->n<limit?n+1:n)>=limit)
                throw new IllegalStateException("실호출 안전 상한 도달");
            var envelope=schema.readObject(user);
            boolean reviewCall=system.startsWith("[SERVER PUBLIC TEXT REVIEW");
            var reviewInput=reviewCall?V5RequestAssembler.object(envelope.get("input")):Map.<String,Object>of();
            Object roleRaw=reviewCall?reviewInput.get("speaker"):envelope.get("role");
            String role=roleRaw instanceof String candidate && Set.of("pudding","wibee","dooji").contains(candidate)?candidate:null;
            boolean open=role!=null && "open".equals(reviewCall?reviewInput.get("stage"):envelope.get("stage"));
            int reviewAttempt=0;
            if(open) {
                if(reviewCall) reviewAttempt=openReview.computeIfAbsent(role,ignored->new AtomicInteger()).incrementAndGet();
                else openGeneration.computeIfAbsent(role,ignored->new AtomicInteger()).incrementAndGet();
            }
            int captureId=report.enabled()?report.beginCall(reviewCall?"public-text-review":envelope.get("role")+"."+envelope.get("stage"),system,user):0;
            Object stageRaw=reviewCall?reviewInput.get("stage"):envelope.get("stage");
            String timingStage=stageRaw instanceof String name && Set.of("analyze","prepare","open","challenge","reply","compare").contains(name)
                    ?name:"UNKNOWN";
            String timingRole=role!=null?role:("common".equals(roleRaw)||"compare".equals(timingStage))?"common":"UNKNOWN";
            String attemptKey=timingRole+"."+timingStage+"."+(reviewCall?"review":"generation");
            int outputAttempt=outputAttempts.computeIfAbsent(attemptKey,ignored->new AtomicInteger()).incrementAndGet();
            long callStarted=System.nanoTime();
            boolean returned=false;
            LlmResult result;
            try {
                result=client.generate(system,user);
                returned=true;
                if (report.enabled()) report.endCall(captureId,result);
            } catch(RuntimeException | Error failure) {
                report.failedCall(captureId,failure);
                String code=failure instanceof com.won.payday.global.exception.BusinessException rejected
                        ?rejected.getErrorCode().name():"UNEXPECTED_RUNTIME";
                outputTrace.failure(timingRole,timingStage,outputAttempt,reviewCall,code);
                if(open && reviewCall) {
                    reviewErrors.incrementAndGet();
                    System.out.printf("LIVE_OPEN_REVIEW role=%s generationAttempt=%d reviewAttempt=%d decision=ERROR reason=PROVIDER%n",
                            role,openGeneration.get(role).get(),reviewAttempt);
                }
                throw failure;
            } finally {
                System.out.printf("LIVE_CALL_TIMING role=%s stage=%s kind=%s outcome=%s elapsedMillis=%d%n",
                        timingRole,timingStage,reviewCall?"REVIEW":"GENERATION",returned?"RETURNED":"ERROR",
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-callStarted));
            }
            outputTrace.response(timingRole,timingStage,outputAttempt,reviewCall,result);
            metrics.add(new Metric(result.elapsedMillis(),result.promptTokens(),result.completionTokens(),result.totalTokens(),result.finishReason(),result.outputState()));
            if(open && reviewCall) {
                int generationAttempt=openGeneration.get(role).get();
                try {
                    var verdict=AnalysisPublicTextReview.parseVerdict(schema,result,(String)envelope.get("review_id"));
                    if(reviewAttempt==1 && verdict.allowed()) firstReviewAllow.incrementAndGet();
                    if(generationAttempt==1 && verdict.allowed()) firstGenerationAllow.incrementAndGet();
                    System.out.printf("LIVE_OPEN_REVIEW role=%s generationAttempt=%d reviewAttempt=%d decision=%s reason=%s millis=%d%n",
                            role,generationAttempt,reviewAttempt,verdict.allowed()?"ALLOW":"REJECT",verdict.reason(),result.elapsedMillis());
                } catch(com.won.payday.global.exception.BusinessException invalid) {
                    reviewErrors.incrementAndGet();
                    System.out.printf("LIVE_OPEN_REVIEW role=%s generationAttempt=%d reviewAttempt=%d decision=ERROR reason=INVALID_VERDICT%n",
                            role,generationAttempt,reviewAttempt);
                }
            }
            return result;
        };
        var gateway=new V5ModelGateway(registry,schema,guard,measured);
        var modelExplanations=new java.util.concurrent.ConcurrentHashMap<String,Map<String,Object>>();
        var modelOpenings=new java.util.concurrent.ConcurrentHashMap<String,String>();
        long started=System.nanoTime();
        boolean priorityAnswered=false;
        int explicitRecoveryCount=0;
        try {
            // 검증 전용 동기 작업 경로. 운영 비동기 실행/lease 경합의 대체 검증이 아니다.
            for(int step=0;step<12;step++) {
                var work=java.util.Objects.requireNonNull(store.work(lease.get()));
                var loaded=financial.load(work);
                var input=java.util.Objects.requireNonNull(loaded.prepared(),"검증된 실제 금융 원천 필요");
                assertNotNull(loaded.aliases());
                assertTrue(input.scope().asOf().isEqual(source),"검증 원천 시각 불일치");
                if(testDate.historical()) {
                    var analysisContext=(Map<?,?>)input.analyze().payload().get("context");
                    assertEquals(29L,amount(analysisContext,"next_payday"),"11/25→12/24 보정 급여일");
                    assertEquals(29L,amount(analysisContext,"comparison_end_day"));
                }
                var renewed=store.checkpoint(lease.get(),loaded.aliases(),work.meeting());
                assertNotNull(renewed,"유효 작업권 필요");
                lease.set(renewed);
                try {
                    var result=workflow.run(input,loaded.syncId(),work.meeting(),
                            request->{
                                var reply=gateway.invoke(request);
                                if (report.enabled()) report.stage("Wire 계약 통과 (금융 승인 아님) | "+request.key(),pretty(reply.response()));
                                if("open".equals(reply.stage())) {
                                    modelExplanations.put(AnalysisWorkflow.role(reply.role()),
                                            V5RequestAssembler.object(reply.response().get("candidate_explanation")));
                                    modelOpenings.put(AnalysisWorkflow.role(reply.role()),(String)reply.response().get("text"));
                                    recordOpeningQuality(request,reply);
                                }
                                return reply;
                            },
                            ()->{},draft->lease.set(java.util.Objects.requireNonNull(
                                    store.checkpoint(lease.get(),loaded.aliases(),draft))));
                    assertTrue(priorityAnswered,"P01 공통 질문 누락");
                    assertEquals(3,result.candidates().size());
                    assertTrue(AnalysisWorkflow.openingsComplete(result.candidates(),result.speeches()));
                    for(var speech:result.speeches()) {
                        String role=(String)speech.get("role");
                        if("MODEL_AUTHORED".equals(speech.get("source")))
                            assertEquals(modelOpenings.get(role),speech.get("message"),"모델 작성 첫 발표 원문 보존");
                        else {
                            assertEquals("SERVER_VERIFIED_FALLBACK",speech.get("source"),"공개 첫 발표 출처 표시");
                            assertNull(modelOpenings.get(role),"서버 대체 문장을 모델 작성으로 기록하지 않는다");
                            assertTrue(speech.get("message") instanceof String message&&!message.isBlank(),
                                    "서버 검산 대체 첫 발표 문구 필요");
                        }
                    }
                    for(var card:result.candidates()) {
                        assertEquals("VALID",card.get("validationStatus"));
                        assertNotNull(card.get("finalReason"),"실제 OPEN 후보 설명 필요");
                        assertFalse(card.get("finalReason").toString().isBlank());
                        var model=java.util.Objects.requireNonNull(modelExplanations.get(card.get("role")),"실제 모델 후보 설명 필요");
                        assertEquals(V5RequestAssembler.object(model.get("final_reason")).get("text"),card.get("finalReason"));
                        assertEquals(AnalysisCandidateVerifier.rows(model.get("advantages")).stream().map(c->c.get("text")).toList(),card.get("advantages"));
                        assertEquals(AnalysisCandidateVerifier.rows(model.get("drawbacks")).stream().map(c->c.get("text")).toList(),card.get("drawbacks"));
                        assertEquals(principal,amount(card,"totalNewAllocationKrw"));
                        var lines=AnalysisCandidateVerifier.rows(card.get("lines"));
                        assertEquals(expected.required("livingKrw").asLong(),lines.stream()
                                .filter(line->"LIVING".equals(line.get("category")))
                                .mapToLong(line->amount(line,"amountKrw")).sum());
                        assertEquals(fixture.required("debtKrw").asLong(),lines.stream()
                                .filter(line->"REQUIRED_DEBT".equals(line.get("category"))&&"KEEP".equals(line.get("timing")))
                                .mapToLong(line->amount(line,"amountKrw")).sum());
                        assertEquals(fixture.required("savingKrw").asLong(),lines.stream()
                                .filter(line->"SAVING".equals(line.get("category"))&&"KEEP".equals(line.get("timing")))
                                .mapToLong(line->amount(line,"amountKrw")).sum());
                        assertFalse(lines.stream().anyMatch(line->"EXTRA_DEBT".equals(line.get("category"))),
                                "미확인 대출 약정 추가 상환 금지");
                    }
                    store.publish(lease.get(),loaded.syncId(),loaded.aliases(),result);
                    assertEquals("READY",store.get(owner,run).state());
                    readyMillis.set(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
                    assertEquals(3,store.candidates(owner,run).candidates().size());
                    assertTrue(calls.get()>=10,"실제 생성 7회 및 OPEN 검토 3회 필요");
                    assertEquals(3,openReview.size(),"세 역할 검토 도달 필요");
                    if (report.enabled()) {
                        report.stage("Java 검산 PASS", "세 후보 VALID, 선택 원금 전액, 생활비 및 대출·적금 KEEP 검산, 미확인 추가 상환 금지, 첫 발표 3개, READY");
                        getData("/runs/"+run);
                        var publicCards=getData("/runs/"+run+"/candidates");
                        report.stage("세 친구의 실제 공개 배분안 요약",candidateSummary(publicCards));
                        if (report.followup()) followup(owner,run,salary,gateway,day,principal,calls);
                        report.complete();
                    }
                    return;
                } catch(AnalysisQuestionState.Waiting waiting) {
                    assertTrue(store.pauseQuestion(lease.get(),loaded.syncId(),loaded.aliases(),waiting.pending()));
                    var current=store.get(owner,run);
                    var q=current.currentQuestion();
                    assertNotNull(q);
                    AnswerInput answer;
                    if(!priorityAnswered) {
                        assertEquals(0,calls.get(),"공통 소비계획 질문은 모델 호출보다 먼저");
                        assertEquals("COMMON",q.askedBy());
                        assertEquals("GLOBAL_CONSTRAINT",q.scope());
                        assertEquals(Set.of(200000L,300000L),q.choices().stream().map(o->o.amountKrw())
                                .collect(Collectors.toSet()));
                        if("SKIP".equals(mode)) answer=new AnswerInput(current.revision(),current.factPackVersion(),
                                AnswerType.SKIP,null,null,false);
                        else {
                            long amount=expected.required("totalVariableKrw").asLong();
                            var option=q.choices().stream().filter(o->Long.valueOf(amount).equals(o.amountKrw()))
                                    .findFirst().orElseThrow();
                            answer=new AnswerInput(current.revision(),current.factPackVersion(),AnswerType.OPTION,
                                    option.optionId(),null,true);
                        }
                        priorityAnswered=true;
                    } else {
                        // 모델이 추가 고객 정보를 요구할 때는 확인되지 않은 값을 지어내지 않는다.
                        assertTrue(q.allowSkip(),"자동 검증에서 확인되지 않은 추가 필수 답변 금지");
                        answer=new AnswerInput(current.revision(),current.factPackVersion(),AnswerType.SKIP,null,null,false);
                    }
                    if (report.enabled()) {
                        report.stage("NEEDS_INPUT | 공통/역할 질문",pretty(q));
                        report.stage("사용자 답변 (테스트 선택)",pretty(answer));
                    }
                    String selectedAnswer=switch(answer.answerType()) {
                        case OPTION -> q.choices().stream().filter(o->o.optionId().equals(answer.optionId()))
                                .map(o->"OPTION: "+o.label()+" ("+o.amountKrw()+"원)").findFirst().orElse("OPTION");
                        case DIRECT_AMOUNT -> "DIRECT_AMOUNT: "+answer.amountKrw()+"원";
                        case SKIP -> "SKIP";
                    };
                    outputTrace.question(q,selectedAnswer);
                    lease.set(store.answer(owner,run,q.questionId(),"live-answer-"+step,answer).lease());
                    assertNotNull(lease.get());
                } catch(com.won.payday.ai.client.LlmProviderException temporary) {
                    // 롤백 실호출 하네스에서만 고객의 명시적 재시도 버튼을 한 번 재현한다.
                    // READY 이후 후속 실패·영구/의미 오류·커밋형 실행을 재시작하지 않는다.
                    if(!temporary.retryable() || explicitRecoveryCount!=0 || readyMillis.get()>=0 || report.execute())
                        throw temporary;
                    var checkpoint=java.util.Objects.requireNonNull(store.work(lease.get())).meeting();
                    int savedCandidates=checkpoint==null?0:checkpoint.validated().size();
                    int savedOpenings=checkpoint==null?0:checkpoint.speeches().size();
                    assertTrue(store.stop(lease.get(),new com.won.payday.ai.dto.AnalysisRunDtos.Issue(
                            com.won.payday.global.exception.ErrorCode.AI_CALL_FAILED.getCode(),
                            "실호출 검증: 일시 공급자 장애",true),
                            com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus.FAILED));
                    var failed=store.get(owner,run);
                    assertEquals("FAILED",failed.state());
                    explicitRecoveryCount++;
                    System.out.printf("LIVE_RECOVERY reason=TRANSIENT_PROVIDER httpStatus=%s savedCandidates=%d savedOpenings=%d attemptsSoFar=%d%n",
                            temporary.httpStatus(),savedCandidates,savedOpenings,calls.get());
                    if(report.enabled()) report.stage("공급자 장애 — 동일 분석 명시적 재시도",
                            "첫 실행은 실패; 저장된 검산 후보 "+savedCandidates+"개, 첫 발표 "+savedOpenings+"개 보존. 전체 호출 상한은 초기화하지 않음.");
                    var restarted=store.start(owner,run,"live-transient-retry-"+step,
                            new RunInput(failed.planVersion(),failed.revision()));
                    lease.set(java.util.Objects.requireNonNull(restarted.lease(),"동일 분석의 새 작업권 필요"));
                    var recovered=java.util.Objects.requireNonNull(store.work(lease.get())).meeting();
                    if(checkpoint!=null) {
                        assertNotNull(recovered);
                        assertEquals(checkpoint.validated(),recovered.validated());
                        assertEquals(checkpoint.speeches(),recovered.speeches());
                    }
                }
            }
            fail("질문/명시적 장애 재개 상한 도달");
        } finally {
            long millis=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
            System.out.printf("LIVE_P01 provider=%s model=%s day=%s clockMode=%s answer=%s memo=%s attempts=%d returnedUsage=%d totalMillis=%d jsonObjectMode=%s reasoningEffort=%s explicitRecoveries=%d%n",
                    provider.provider(),provider.model(),day,testDate.clockMode(),mode,memoMode,Math.min(calls.get(),limit),metrics.size(),millis,provider.jsonObjectMode(),provider.reasoningEffortLabel(System.getenv()),explicitRecoveryCount);
            System.out.printf("LIVE_OPEN_SUMMARY generationRoles=%d firstReviewReached=%d firstReviewAllow=%d firstGenerationAllow=%d generationAttempts=%d reviewAttempts=%d reviewErrors=%d readyMillis=%s%n",
                    openGeneration.size(),openReview.size(),firstReviewAllow.get(),firstGenerationAllow.get(),
                    openGeneration.values().stream().mapToInt(AtomicInteger::get).sum(),
                    openReview.values().stream().mapToInt(AtomicInteger::get).sum(),reviewErrors.get(),
                    readyMillis.get()<0?"NOT_READY":Long.toString(readyMillis.get()));
            if (report.enabled()) {
                boolean allUsage=metrics.size()==Math.min(calls.get(),limit)
                        && metrics.stream().allMatch(m->m.input()!=null&&m.output()!=null&&m.total()!=null);
                String usage=allUsage
                        ?"input="+metrics.stream().mapToLong(Metric::input).sum()
                            +" / output="+metrics.stream().mapToLong(Metric::output).sum()
                            +" / total="+metrics.stream().mapToLong(Metric::total).sum()
                        :"UNKNOWN (실패 호출 또는 사용량 미제공 포함)";
                report.stage("실행 측정 요약","호출="+Math.min(calls.get(),limit)+" / 사용량 반환="+metrics.size()
                        +" / elapsedMillis="+millis+" / "+usage);
            }
            for(var metric:metrics) System.out.printf("LIVE_USAGE millis=%d input=%s output=%s total=%s finishReason=%s outputState=%s%n",
                    metric.millis(),metric.input(),metric.output(),metric.total(),metric.finishReason(),metric.outputState());
        }
        } finally { report=LiveAiReport.disabled(); }
    }

    /** 실제 수락된 OPEN에 한해서 인용 구조를 기록한다. 의미/문체 품질에 대한 자동 PASS는 아니다. */
    private void recordOpeningQuality(V5RequestAssembler.Request request,V5ModelGateway.WireResult reply) {
        var catalog=V5RequestAssembler.object(request.payload().get("candidate_explanation_facts"));
        var facts=AnalysisCandidateVerifier.rows(catalog.get("facts"));
        var explanation=V5RequestAssembler.object(reply.response().get("candidate_explanation"));
        var advantages=AnalysisCandidateVerifier.rows(explanation.get("advantages")).stream()
                .flatMap(claim->AnalysisCandidateVerifier.strings(claim.get("fact_ids")).stream()).collect(Collectors.toSet());
        var reason=AnalysisCandidateVerifier.strings(V5RequestAssembler.object(explanation.get("final_reason")).get("fact_ids"));
        long directAvailable=facts.stream().filter(f->"advantages".equals(f.get("kind")) && "DIRECT_PLANNED".equals(f.get("source_scope"))).count();
        long directCited=facts.stream().filter(f->"advantages".equals(f.get("kind")) && "DIRECT_PLANNED".equals(f.get("source_scope"))
                && advantages.contains(f.get("fact_id"))).count();
        long scheduledCited=facts.stream().filter(f->"advantages".equals(f.get("kind")) && "SCHEDULED_KEEP".equals(f.get("source_scope"))
                && advantages.contains(f.get("fact_id"))).count();
        long directReasonCited=facts.stream().filter(f->("choice".equals(f.get("kind")) || "DIRECT_PLANNED".equals(f.get("source_scope")))
                && reason.contains(f.get("fact_id"))).count();
        System.out.printf("LIVE_OPEN_QUALITY role=%s directAdvantageAvailable=%d directAdvantageCited=%d scheduledAdvantageCited=%d directReasonCited=%d humanReview=PENDING%n",
                reply.role(),directAvailable,directCited,scheduledCited,directReasonCited);
        if(report.enabled()) report.stage("OPEN 설명 품질 검토 | "+reply.role(),
                pretty(Map.of("directAdvantageAvailable",directAvailable,"directAdvantageCited",directCited,
                        "scheduledAdvantageCited",scheduledCited,"directReasonCited",directReasonCited,
                        "humanReview","PENDING: 실제 원문으로 선택 이유 구체성, 조건 보존, 고유 전략 및 자연스러운 말투 확인")));
    }

    /** 기존 독립 합성 회귀 원안으로만 검증: 실제 모델은 common.compare에만 사용한다. DB/REST 미검증. */
    private void verifyChangedComparisonFixture(int limit) throws Exception {
        var fixture=LiveAiComparisonFixture.create(schema,guard);
        var calls=new AtomicInteger();
        LlmClient measured=(system,user)->{
            if(calls.getAndUpdate(n->n<limit?n+1:n)>=limit)
                throw new IllegalStateException("실호출 안전 상한 도달");
            int id=report.beginCall(system.startsWith("[SERVER PUBLIC TEXT REVIEW")?"public-text-review":"common.compare",system,user);
            try {
                var result=client.generate(system,user);
                report.endCall(id,result);
                return result;
            } catch(RuntimeException | Error failure) {
                report.failedCall(id,failure);
                throw failure;
            }
        };
        var gateway=new V5ModelGateway(registry,schema,guard,measured);
        report.stage("검증 범위","합성 수정 fixture만 사용. P01 실제 후보/의견/적용/승인/실행은 NOT_RUN.");
        report.stage("독립 기대값","원금 1,000원; 생활비 500원 유지, 추가 현금 200→300원, 증권 입금 300→200원. 기존 Java 회귀 원천, 실제 모델 생성 안 아님.");
        var wireAccepted=new java.util.concurrent.atomic.AtomicBoolean();
        var result=workflow.revise(fixture.input(),fixture.revision(),gateway::comparisonEnabled,request->{
            assertEquals("common.compare",request.key());
            var wire=gateway.invoke(request);
            report.stage("Wire 계약 통과 | common.compare",pretty(wire.response()));
            wireAccepted.set(true);
            return wire;
        });
        var impact=result.impact();
        report.stage("합성 변경 비교 결과",pretty(impact));
        assertTrue(impact.executable());
        assertNotNull(impact.previewId());
        assertNotNull(result.checked());
        assertTrue(impact.issues().isEmpty());
        assertEquals(fixture.revision().originalLines(),impact.original());
        assertEquals(List.of(500L,200L,300L),impact.original().stream().map(x->amount(x,"amountKrw")).toList());
        assertEquals(List.of(500L,300L,200L),impact.edited().stream().map(x->amount(x,"amountKrw")).toList());
        assertEquals(1000L,impact.edited().stream().mapToLong(x->amount(x,"amountKrw")).sum());
        assertEquals(List.of(100L,-100L),impact.changes().stream()
                .map(com.won.payday.ai.dto.AnalysisRunDtos.Change::deltaKrw).toList());
        assertEquals(impact.original().getFirst(),impact.edited().getFirst());
        boolean accepted=calls.get()>=2&&wireAccepted.get()&&impact.aiExplanation()!=null
                &&!impact.tradeoffs().contains("AI 비교 설명을 생성하지 못해 서버 검산 결과를 표시합니다.");
        report.stage("합성 변경 Java 검산 PASS / 실제 AI 비교 "+(accepted?"PASS":"FAIL"),
                pretty(Map.of("scope","COMPARE_FIXTURE","providerAttempts",calls.get(),"actualModelAccepted",accepted,
                        "p01ChangedComparison","NOT_RUN","execution","NOT_RUN")));
        assertTrue(accepted,"합성 변경 비교의 실제 모델 미수락/미호출");
    }

    private static String candidateSummary(Map<?,?> publicCards) {
        var summary=new StringBuilder();
        for (Object raw:(List<?>)publicCards.get("candidates")) {
            var card=(Map<?,?>)raw;
            summary.append(card.get("role")).append(" | ").append(card.get("validationStatus"))
                    .append(" | 합계 ").append(String.format(java.util.Locale.KOREA,"%,d원",amount(card,"totalNewAllocationKrw"))).append('\n');
            for (Object rawLine:(List<?>)card.get("lines")) {
                var line=(Map<?,?>)rawLine;
                summary.append("  ").append(line.get("category")).append(" / ").append(line.get("purpose"))
                        .append(" / ").append(String.format(java.util.Locale.KOREA,"%,d원",amount(line,"amountKrw")))
                        .append(" / ").append(line.get("timing")).append(" / ").append(line.get("executionDate")).append('\n');
            }
            summary.append('\n');
        }
        return summary.toString();
    }

    /** 실제 서비스/DTO/검증 경계 재사용. 의견·비교 worker만 동기화한다. */
    private void followup(long owner,UUID run,String salary,V5ModelGateway gateway,String day,
                          long principal,AtomicInteger calls) throws Exception {
        String path="/runs/"+run;
        var ready=getData(path);
        assertEquals("READY",ready.get("state"));
        assertEquals(List.of(),ready.get("opinions"));
        var cards=LiveAiFollowup.rows(getData(path+"/candidates").get("candidates"));
        var service=new AnalysisRunService(store,registry,new org.springframework.core.task.SyncTaskExecutor(),financial,workflow,gateway,context.getBean(StudentAnalysisAccess.class));
        var modelProblems=new ArrayList<String>();
        var coverageProblems=new ArrayList<String>();
        boolean full=report.scope()==LiveAiReport.Scope.FULL;
        if (full) {
            int pair=0;
            // 테스트가 명시적으로 여섯 방향을 모두 요청한다. 운영에서 고정 회의를 강제하는 것이 아니다.
            for (var target:cards) {
                String candidate=(String)target.get("candidateId");
                String targetRole=(String)target.get("role");
                for (String opponent:List.of("PUDDING","WIBEE","DOOJI")) {
                    if (opponent.equals(targetRole)) continue;
                    String key="live-report-opinion-"+(++pair);
                    var current=getData(path);
                    var body=Map.<String,Object>of("candidateId",candidate,"opponentRole",opponent,
                            "revision",current.get("revision"),"factPackVersion",current.get("factPackVersion"),
                            "planVersion",current.get("planVersion"));
                    var input=com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput.fromJson(body);
                    report.stage("요청형 의견 | 테스트 선택 "+opponent+" → "+targetRole,pretty(body));
                    int before=calls.get();
                    assertTrue(service.opinion(owner,run,key,input).accepted());
                    var after=getData(path);
                    assertEquals("READY",after.get("state"));
                    var opinion=LiveAiFollowup.rows(after.get("opinions")).stream()
                            .filter(x->candidate.equals(x.get("candidateId"))&&opponent.equals(x.get("opponentRole")))
                            .findFirst().orElseThrow();
                    if (!"COMPLETED".equals(opinion.get("status")))
                        report.stage("의견 작업 상태 | "+opponent+" → "+targetRole,
                                "FAIL: COMPLETED 미도달. 구조 검증 중단; 이후 단계는 미검증.");
                    assertEquals("COMPLETED",opinion.get("status"));
                    assertEquals(List.of(),opinion.get("issues"));
                    var speeches=LiveAiFollowup.rows(after.get("speeches"));
                    var opening=speeches.stream().filter(x->candidate.equals(x.get("candidateId"))
                            &&"OPENING".equals(x.get("stage"))).findFirst().orElseThrow();
                    var challenge=speeches.stream().filter(x->java.util.Objects.equals(opinion.get("challengeMessageId"),x.get("messageId")))
                            .findFirst().orElseThrow();
                    var reply=speeches.stream().filter(x->java.util.Objects.equals(opinion.get("replyMessageId"),x.get("messageId")))
                            .findFirst().orElseThrow();
                    assertEquals("CHALLENGE",challenge.get("stage"));
                    assertEquals(opponent,challenge.get("role"));
                    assertEquals(List.of(opening.get("messageId")),challenge.get("replyToMessageIds"));
                    assertEquals("REPLY",reply.get("stage"));
                    assertEquals(targetRole,reply.get("role"));
                    assertEquals(List.of(challenge.get("messageId")),reply.get("replyToMessageIds"));
                    // 공개 출처와 승인된 합성 세션의 저장 출처가 같은지 확인한다.
                    var sources=jdbc.queryForMap("""
                            SELECT entry->>'challengeSource' AS challenge_source, entry->>'replySource' AS reply_source
                            FROM analysis_session a, LATERAL jsonb_array_elements(a.session_data #> '{opinions,entries}') AS x(entry)
                            WHERE a.id=? AND a.user_id=? AND entry->>'candidateId'=? AND entry->>'opponentRole'=?
                            """,run,owner,candidate,opponent);
                    assertEquals(sources.get("challenge_source"),challenge.get("source"));
                    assertEquals(sources.get("reply_source"),reply.get("source"));
                    int attempts=calls.get()-before;
                    report.stage("의견 실제 출처 | "+opponent+" → "+targetRole,
                            pretty(Map.of("source",sources,"providerAttempts",attempts)));
                    boolean accepted=LiveAiFollowup.acceptedOpinion(sources,attempts);
                    report.stage("의견 실제 모델 검증 | "+opponent+" → "+targetRole,
                            accepted?"PASS: 반박·재반박 모두 검토 통과 모델 원문":"FAIL: 모델 미수락/서버 대체 또는 호출 부족");
                    if (!accepted) modelProblems.add("의견 "+opponent+" → "+targetRole+": 모델 미수락/서버 대체");
                    int once=calls.get();
                    assertFalse(service.opinion(owner,run,key,input).accepted(),"같은 요청 재사용");
                    assertEquals(once,calls.get(),"같은 의견 재요청은 모델 재호출 금지");
                }
            }
            assertEquals(6,pair);
            var opinionState=getData(path);
            assertEquals(6,LiveAiFollowup.rows(opinionState.get("opinions")).size());
            assertEquals(15,LiveAiFollowup.rows(opinionState.get("speeches")).size());
            assertEquals(cards,LiveAiFollowup.rows(getData(path+"/candidates").get("candidates")),
                    "의견 생성은 검산된 고정 후보를 변경하지 않는다");
            report.stage("의견 6조합 / 12발언", "반박·재반박 연결 및 멱등 재요청, 원래 후보 불변 검증");

            report.stage("의견 6조합 실제 모델 수락",
                    modelProblems.isEmpty()?"PASS: 모든 반박·재반박 모델 선택":"FAIL: "+String.join("; ",modelProblems));
        } else {
            report.stage("의견 6조합 / 12발언","NOT_RUN: ORIGINAL_EXECUTION 범위 밖; 이전 실행 결과를 현재 실행 PASS로 가져오지 않는다.");
        }
        var all=getData(path);

        // 현행 API는 기존 행만 수정하며 필수액과 원금 전액을 보존한다.
        // 안전한 두 행 수정이 없으면 가짜 행/금액이나 무변경 미리보기로 대체하지 않는다.
        var chosen=full?LiveAiFollowup.choose(cards,day).orElse(null):null;
        var card=chosen==null?LiveAiFollowup.chooseOriginal(cards,day).orElseThrow():chosen.card();
        String candidate=(String)card.get("candidateId");
        putData(path+"/selection",Map.of("candidateId",candidate,"revision",all.get("revision"),
                "factPackVersion",all.get("factPackVersion"),"planVersion",all.get("planVersion")));
        var selected=getData(path);
        Map<?,?> latest=selected;
        var appliedLines=LiveAiFollowup.rows(card.get("lines"));
        String previewId=null;
        if (!full) {
            report.stage("실제 변경 비교","NOT_RUN: ORIGINAL_EXECUTION 범위 밖; 실제 VALID CANDIDATE만 적용.");
        } else if (chosen==null) {
            String reason="실제 후보에 안전한 두 행 증감 조합 없음";
            coverageProblems.add("실제 변경 비교 NOT_RUN: "+reason);
            report.stage("실제 변경 비교","NOT_RUN: "+reason+". 원안 적용·승인 검증은 계속 진행.");
        } else {
            var edit=Map.<String,Object>of("planVersion",selected.get("planVersion"),"revision",selected.get("revision"),
                    "factPackVersion",selected.get("factPackVersion"),"items",chosen.edits());
            report.stage("실제 수정 비교 — 증권 입금 감소 / 추가 현금 증가 (테스트 선택)",pretty(edit));
            int beforeCompare=calls.get();
            service.revise(owner,run,"live-report-revision",com.won.payday.ai.dto.AnalysisRunDtos.EditInput.fromJson(edit));
            latest=getData(path);
            if (Set.of("BLOCKED","FAILED").contains(latest.get("state"))) {
                // 현행 API-30 CANDIDATE 경로는 수정 차단/실패 이후에도 원안을 다시 검산한다.
                coverageProblems.add("실제 변경 비교 FAIL: 서버 수정 검산/작업 실패");
                report.stage("실제 변경 비교","FAIL: 서버가 수정안을 차단하거나 작업 실패. 원안 적용·승인 검증을 계속 진행.");
            } else {
                assertEquals("READY",latest.get("state"));
                assertInstanceOf(Map.class,latest.get("impact"));
                var impact=(Map<?,?>)latest.get("impact");
                assertEquals(true,impact.get("executable"));
                assertNotNull(impact.get("previewId"));
                assertEquals(List.of(),impact.get("issues"));
                assertEquals(card.get("lines"),impact.get("original"));
                var edited=LiveAiFollowup.rows(impact.get("edited"));
                var changes=LiveAiFollowup.rows(impact.get("changes"));
                assertEquals(2,changes.size());
                assertEquals(Map.of(chosen.cash().get("lineId"),chosen.delta(),chosen.deposit().get("lineId"),-chosen.delta()),
                        changes.stream().collect(Collectors.toMap(x->x.get("lineId"),x->amount(x,"deltaKrw"))));
                assertEquals(principal,edited.stream().mapToLong(x->amount(x,"amountKrw")).sum());
                assertEquals(amount(chosen.cash(),"amountKrw")+chosen.delta(),
                        amount(edited.stream().filter(x->chosen.cash().get("lineId").equals(x.get("lineId"))).findFirst().orElseThrow(),"amountKrw"));
                var editedDeposit=edited.stream().filter(x->chosen.deposit().get("lineId").equals(x.get("lineId"))).findFirst().orElseThrow();
                long revisedDeposit=amount(chosen.deposit(),"amountKrw")-chosen.delta();
                assertEquals(revisedDeposit,amount(editedDeposit,"amountKrw"));
                assertEquals(day,editedDeposit.get("executionDate"));
                for (var original:LiveAiFollowup.rows(impact.get("original"))) {
                    if (original.get("lineId").equals(chosen.cash().get("lineId"))
                            || original.get("lineId").equals(chosen.deposit().get("lineId"))) continue;
                    assertEquals(original,edited.stream().filter(x->original.get("lineId").equals(x.get("lineId"))).findFirst().orElseThrow(),
                            "수정하지 않은 필수 및 기타 배정은 그대로 유지");
                }
                boolean compareFallback=LiveAiFollowup.hasCompareFallback(impact);
                int compareAttempts=calls.get()-beforeCompare;
                boolean accepted=compareAttempts>=2&&!compareFallback&&impact.get("aiExplanation")!=null;
                if (!accepted) modelProblems.add("수정 비교: 모델 미호출 또는 서버 대체");
                report.stage("수정 Java 재검산 PASS / AI 비교 "+(accepted?"PASS":"FAIL"),pretty(Map.of(
                        "principalKrw",principal,"deltaKrw",chosen.delta(),"editedDepositKrw",revisedDeposit,
                        "providerAttempts",compareAttempts,"serverFallback",compareFallback)));
                previewId=(String)impact.get("previewId");
                appliedLines=edited;
            }
        }

        // 실제로 검산된 수정안이 있는 경우 PREVIEW, 그렇지 않으면 보존된 CANDIDATE 원안만 적용.
        String source=previewId==null?"CANDIDATE":"PREVIEW";
        var applyBody=new LinkedHashMap<String,Object>(Map.of("salaryId",salary,"candidateId",candidate,
                "revision",latest.get("revision"),"factPackVersion",latest.get("factPackVersion"),
                "expectedPlanVersion",latest.get("planVersion"),"source",source));
        if (previewId!=null) applyBody.put("previewId",previewId);
        var plan=postData(path+"/apply","live-report-apply",applyBody,200);
        assertEquals("READY_FOR_CONFIRMATION",plan.get("status"));
        assertEquals(principal,amount(plan,"principalKrw"));
        assertEquals(0L,amount(plan,"unallocatedKrw"));
        em.flush();
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM analysis_session WHERE id=?",Long.class,run));
        assertEquals(principal,jdbc.queryForObject("""
                SELECT sum(i.planned_amount) FROM allocation_item i JOIN allocation_plan p ON p.id=i.plan_id
                WHERE p.user_id=?
                """,Long.class,owner));
        String planPath="/plans/"+plan.get("planId");
        var detail=getData(planPath);
        assertEquals(List.of(),detail.get("approvalQuotes"),"P01 미확인 대출 추가 상환 금지");
        var approveBody=Map.of("planVersion",plan.get("version"),"confirmed",true,"confirmedQuotes",List.of());
        var approved=postData(planPath+"/approvals","live-report-approve",approveBody,201);
        assertEquals(plan.get("planId"),approved.get("planId"));
        assertEquals(amount(plan,"version"),amount(approved,"planVersion"));
        assertEquals(approved,postData(planPath+"/approvals","live-report-approve",approveBody,200));
        assertEquals("APPROVED",((Map<?,?>)getData(planPath).get("plan")).get("status"));
        var items=LiveAiFollowup.rows(approved.get("items"));
        var keep=items.stream().filter(x->"KEEP".equals(x.get("timing"))).findFirst().orElseThrow();
        var blocked=postData(planPath+"/items/"+keep.get("lineId")+"/execution-check","live-report-keep",
                Map.of("approvalId",approved.get("approvalId"),"planVersion",approved.get("planVersion"),
                        "requestedKrw",keep.get("amountKrw")),200);
        assertEquals("BLOCKED",blocked.get("status"));
        assertNull(blocked.get("checkRef"));
        report.stage("최종 적용 / 고객 승인 / KEEP 차단",
                "PASS: "+source+" 적용, 원금 전액·임시 세션 삭제·승인 재요청·KEEP 직접 실행 차단");
        var runtime=Runtime.getRuntime();
        System.out.printf("LIVE_HEAP stage=before_dashboard usedMiB=%d maxMiB=%d%n",
                (runtime.totalMemory()-runtime.freeMemory())/(1024*1024),runtime.maxMemory()/(1024*1024));
        var beforeHome=getData("/dashboard");
        assertEquals(true,beforeHome.get("hasPlan"));
        getData("/calendar?month="+day.substring(0,7));
        report.stage("대시보드 / 캘린더 조회","PASS: 승인된 "+source+" 계획 조회");

        var expectedDeposit=LiveAiFollowup.directDeposit(appliedLines,day).orElse(null);
        Map<?,?> direct=null;
        Map<String,?> checkBody=null;
        Map<?,?> check=null;
        String itemPath=null;
        long depositAmount=0L;
        if (expectedDeposit==null) {
            coverageProblems.add("NOW 증권 입금 실행 전 확인 NOT_RUN: 선택된 계획에 해당 항목 없음");
            report.stage("NOW 증권 입금 실행 전 확인","NOT_RUN: 적용된 계획에 당일 직접 증권 입금 없음");
        } else {
            depositAmount=amount(expectedDeposit,"amountKrw");
            final long expectedAmount=depositAmount;
            var matching=items.stream().filter(x->"NOW".equals(x.get("timing"))
                    &&"SECURITIES_DEPOSIT".equals(x.get("purpose"))&&day.equals(x.get("executionDate"))
                    &&amount(x,"amountKrw")==expectedAmount).toList();
            assertEquals(1,matching.size(),"적용된 계획에서 검산한 증권 입금 항목 확인");
            direct=matching.getFirst();
            assertEquals(depositAmount,amount(direct,"executionTotalKrw"));
            itemPath=planPath+"/items/"+direct.get("lineId");
            checkBody=Map.of("approvalId",approved.get("approvalId"),"planVersion",approved.get("planVersion"),
                    "requestedKrw",depositAmount);
            check=postData(itemPath+"/execution-check","live-report-check",checkBody,200);
            assertEquals("READY",check.get("status"));
            assertNotNull(check.get("checkRef"));
            assertEquals(depositAmount,amount(check,"currentlyExecutableKrw"));
            report.stage("NOW 증권 입금 실행 전 확인","PASS: 적용된 "+source+" 계획의 실제 금액으로 확인");
        }
        // 누락/대체를 PASS로 바꾸지 않는다. 가능한 롤백 검증을 끝까지 수행한 후 엄격하게 실패시킨다.
        boolean fullyVerified=modelProblems.isEmpty()&&coverageProblems.isEmpty();
        report.stage("후속 검증 종합",pretty(Map.of("scope",report.scope().name(),
                "status",fullyVerified?"PASS":"INCOMPLETE / FAILED",
                "modelProblems",modelProblems,"coverageProblems",coverageProblems,"appliedSource",source)));
        if (!report.execute() || !fullyVerified)
            report.stage("모의 출금 / 최종 실행 결과",
                    !report.execute()?"NOT_RUN: 기본 롤백 모드. 별도 당일 일회용 DB 커밋형 실행 승인 필요."
                            :"NOT_RUN: 모델 실패 또는 미검증 단계가 있어 커밋하지 않음.");
        assertTrue(fullyVerified,"후속 실모델 검증 실패/미실행; 보고서 단계별 결과 확인");
        if (report.execute())
            verifyCommittedExecution(owner,day,planPath,itemPath,direct,checkBody,check,beforeHome,depositAmount);
    }

    /** 실제 시연일·일회용 review DB·추가 승인에서만 실행. 자동 복구/삭제하지 않는다. */
    private void verifyCommittedExecution(long owner,String day,String planPath,String itemPath,Map<?,?> direct,
                                         Map<String,?> checkBody,Map<?,?> check,Map<?,?> beforeHome,long total) throws Exception {
        long bank=jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key='P01-B001'",Long.class,owner);
        long securities=jdbc.queryForObject("SELECT cash_balance FROM securities_account WHERE user_id=? AND source_account_key='P01-SEC001'",Long.class,owner);
        long txns=jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class);
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_execution",Long.class));
        assertTrue(TestTransaction.isActive());
        report.stage("격리 커밋 경계", "이후 합성 계정/계획/실행 증빙은 DB에 남음. 별도 초기 archive로 재준비 필요.");
        em.flush();
        TestTransaction.flagForCommit();
        TestTransaction.end();
        var body=new LinkedHashMap<String,Object>(checkBody);
        body.put("checkRef",check.get("checkRef"));
        body.put("confirmed",true);
        String executePath=itemPath+"/executions";
        var intake=postData(executePath,"live-report-execution",body,202);
        assertEquals("PENDING",intake.get("status"));
        var receipt=getData("/executions/"+intake.get("executionId"));
        assertEquals("SUCCEEDED",receipt.get("status"));
        assertEquals(total,amount(receipt,"executedKrw"));
        assertEquals(0L,amount(receipt,"remainingKrw"));
        assertEquals(receipt,postData(executePath,"live-report-execution",body,200));
        assertEquals(bank-total,jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key='P01-B001'",Long.class,owner));
        assertEquals(securities+total,jdbc.queryForObject("SELECT cash_balance FROM securities_account WHERE user_id=? AND source_account_key='P01-SEC001'",Long.class,owner));
        assertEquals(txns+1,jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class));
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM allocation_execution",Long.class));
        assertEquals(1L,jdbc.queryForObject("""
                SELECT count(*) FROM allocation_execution e JOIN allocation_plan p ON p.id=e.plan_id
                JOIN bank_transaction b ON b.id=e.mock_transaction_id
                JOIN securities_transaction s ON s.bank_transaction_id=b.id
                JOIN transaction_match m ON m.bank_transaction_id=b.id AND m.securities_transaction_id=s.id
                WHERE p.user_id=? AND e.status='EXECUTED' AND e.executed_amount=?
                AND b.category='FIXED_SAVING' AND b.consumption_included=false AND b.amount=?
                AND s.trans_type='CASH_DEPOSIT' AND s.product_code IS NULL AND s.amount=b.amount
                AND m.match_type='SECURITIES_TRANSFER' AND m.match_status='CONFIRMED' AND m.matched_amount=b.amount
                """,Long.class,owner,total,total));
        var after=getData("/dashboard");
        for (String field:List.of("reservedKrw","remainingLivingKrw","spentKrw"))
            assertEquals(beforeHome.get(field),after.get(field));
        assertFalse(LiveAiFollowup.rows(after.get("pending")).stream().anyMatch(x->direct.get("lineId").equals(x.get("lineId"))));
        var detail=getData(planPath);
        assertTrue(LiveAiFollowup.rows(detail.get("executions")).stream().anyMatch(x->
                intake.get("executionId").equals(x.get("executionId"))&&"SUCCEEDED".equals(x.get("status"))));
        long postedTransaction=jdbc.queryForObject("""
                SELECT e.mock_transaction_id FROM allocation_execution e
                JOIN allocation_plan p ON p.id=e.plan_id
                WHERE p.user_id=? AND e.status='EXECUTED'
                """,Long.class,owner);
        String postedRef=SetupReferences.ref(owner,"calendar-bank",postedTransaction);
        var calendar=getData("/calendar?month="+day.substring(0,7));
        var postedRows=LiveAiFollowup.rows(calendar.get("entries")).stream()
                .filter(x->postedRef.equals(x.get("entryId"))).toList();
        assertEquals(1,postedRows.size(),"이번 모의 입금 거래의 달력 항목 정확히 한 건");
        var posted=postedRows.getFirst();
        assertEquals("POSTED",posted.get("state"));
        assertEquals(day,posted.get("date"));
        assertEquals("OUT",posted.get("direction"));
        assertEquals("저축·투자 납입",posted.get("label"));
        assertEquals(total,amount(posted,"amountKrw"));
        var history=getData("/plans");
        assertEquals(total,amount(LiveAiFollowup.rows(history.get("items")).getFirst(),"actualExecutedKrw"));
        getData("/assets");
        report.stage("실제 모의 증권계좌 입금 PASS",pretty(Map.of("executedKrw",total,"bankBeforeKrw",bank,
                "bankAfterKrw",bank-total,"securitiesBeforeKrw",securities,"securitiesAfterKrw",securities+total,
                "idempotent",true,"postedCalendar",true,"dashboardLivingUnchanged",true)));
    }
}
