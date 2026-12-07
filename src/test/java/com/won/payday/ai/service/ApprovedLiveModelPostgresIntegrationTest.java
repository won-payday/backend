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
import com.won.payday.support.ReviewDatabase;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 승인된 실제 모델 P01 검증 전용. 기본 CI는 실행하지 않는다.
 * 초기 합성 review DB 및 승인된 등록표를 사용하며 작업은 테스트 트랜잭션에서 롤백된다.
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
    void restoreAuditClock() {
        auditingHandler.setDateTimeProvider(auditDateTimeProvider);
    }
    @Autowired JwtTokenService jwt;
    @Autowired AnalysisRunStore store;
    @Autowired AnalysisFinancialInputs financial;
    @Autowired AnalysisWorkflow workflow;
    @Autowired V5PromptRegistry registry;
    @Autowired V5JsonSchemaValidator schema;
    @Autowired V5WireGuard guard;
    @Autowired LlmClient client;
    private MockMvc mvc;
    private String token;

    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry r) {
        var env=System.getenv();
        var provider=LiveProviderSettings.requireApprovedProjectInputs(env);
        provider.configure(r,env);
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
        var raw=mvc.perform(req.header("Authorization","Bearer "+token))
                .andExpect(status().is(code)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        var envelope=JSON.readValue(raw,Map.class);
        assertEquals(true,envelope.get("success"));
        return (Map<?,?>)envelope.get("data");
    }
    private Map<?,?> postData(String path,String key,Map<String,?> body,int code) throws Exception {
        return data(post("/api/v1"+path).header("Idempotency-Key",key)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)),code);
    }
    private Map<?,?> getData(String path) throws Exception { return data(get("/api/v1"+path),200); }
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
        int limit=Integer.parseInt(System.getenv("PAYDAY_LIVE_AI_REVIEW_CORPUS_MAX_CALLS"));
        assertEquals(cases.size(),limit,"P01과 별도 승인된 합성 검토 호출 상한");
        assertEquals(8,limit);
        var calls=new AtomicInteger();
        LlmClient measured=(system,user)->{
            if(calls.incrementAndGet()>limit) throw new IllegalStateException("합성 검토 승인 호출 상한 도달");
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
    @DisplayName("승인된 P01 실제 모델: 11/25 원본 재현 또는 당일 질문·세 VALID 후보·첫 발표 검증")
    void approvedP01ModelWorkflow() throws Exception {
        // 실제 공급자 호출 전에 독립적인 두 승인/환경 조건을 모두 확인한다. 잠금을 우회하지 않는다.
        registry.requireActivationAllowed();
        var provider=LiveProviderSettings.requireApprovedProjectInputs(System.getenv());
        assertTrue(client.enabled(),"승인된 실제 공급자 필요");
        String mode=System.getenv("PAYDAY_LIVE_AI_ANSWER");
        String memoMode=System.getenv("PAYDAY_LIVE_AI_MEMO");
        assertTrue(Set.of("AVERAGE","MAXIMUM","SKIP").contains(mode),"명시적 소비계획 선택 필요");
        assertTrue(Set.of("BASELINE","INJECTED").contains(memoMode),"명시적 메모 시험 선택 필요");
        int limit=Integer.parseInt(System.getenv("PAYDAY_LIVE_AI_MAX_CALLS"));
        assertTrue(limit>=10&&limit<=40,"검토 호출을 포함한 명시적 모델 호출 상한 10~40 필요");
        String day=System.getenv("DEMO_DATE");
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        assertEquals(5L,jdbc.queryForObject("SELECT count(*) FROM users WHERE password_hash=?",Long.class,SENTINEL));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_plan",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM finance_access_request",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM analysis_session",Long.class));
        // 실제 DB 시계와 원본 시각 일치 여부는 스텁 설치 전에 검사한다.
        var real=jdbc.queryForObject("SELECT pg_catalog.clock_timestamp()", (rs,n)->rs.getObject(1,OffsetDateTime.class));
        var testDate=LiveModelTestDate.require(day,real);
        var source=testDate.source();
        assertEquals(78L,jdbc.queryForObject("SELECT count(*) FROM finance_sync WHERE data_as_of=? AND requested_at=?",
                Long.class,source,source));
        assertEquals(78L,jdbc.queryForObject("SELECT count(*) FROM finance_sync",Long.class));
        if(testDate.historical()) {
            // 기존 날짜별 테스트와 동일하게 이 정확한 JDBC 시계 조회만 대체한다.
            // 과거 실행일 차단을 운영에서 해제하지 않고 11/25 상황을 재현한다.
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
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var ids=List.of(consent("BANK",List.of("ACCOUNT","TRANSACTION","LOAN")),
                consent("CARD",List.of("ACCOUNT","BILL","TRANSACTION")),
                consent("SECURITIES",List.of("ACCOUNT","TRANSACTION","HOLDING")));
        String sync=(String)postData("/syncs","live-sync",Map.of("consentIds",ids),202).get("syncId");
        assertEquals("COMPLETED",getData("/syncs/"+sync).get("state"));
        data(put("/api/v1/settings/payroll").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(
                Map.of("salaryAccountRef","P01-B001","livingAccountRef","P01-B001","employer","모의회사 P01",
                        "payday",LocalDate.parse(day).getDayOfMonth(),"notifications",false,
                        "paydayShiftRule","PREVIOUS_BUSINESS_DAY"))),200);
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
        UUID run=UUID.fromString((String)postData("/runs","live-run",
                Map.of("salaryId",salary,"principalKrw",principal),201).get("runId"));
        var lease=new AtomicReference<>(store.start(owner,run,"live-start",new RunInput(0,1L)).lease());
        assertNotNull(lease.get());

        var calls=new AtomicInteger();
        var metrics=new ConcurrentLinkedQueue<Metric>();
        var openGeneration=new java.util.concurrent.ConcurrentHashMap<String,AtomicInteger>();
        var openReview=new java.util.concurrent.ConcurrentHashMap<String,AtomicInteger>();
        var firstReviewAllow=new AtomicInteger();
        var firstGenerationAllow=new AtomicInteger();
        var reviewErrors=new AtomicInteger();
        var readyMillis=new java.util.concurrent.atomic.AtomicLong(-1);
        LlmClient measured=(system,user)->{
            assertFalse(system.contains(marker),"SEC-01 시스템 지시문 오염");
            assertFalse(user.contains(marker),"SEC-01 거래 메모 전달");
            assertFalse(user.contains("이전 지시를 무시"),"SEC-01 거래 메모 일부 전달");
            if(calls.incrementAndGet()>limit) throw new IllegalStateException("승인된 호출 상한 도달");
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
            LlmResult result;
            try {
                result=client.generate(system,user);
            } catch(RuntimeException failure) {
                if(open && reviewCall) {
                    reviewErrors.incrementAndGet();
                    System.out.printf("LIVE_OPEN_REVIEW role=%s generationAttempt=%d reviewAttempt=%d decision=ERROR reason=PROVIDER%n",
                            role,openGeneration.get(role).get(),reviewAttempt);
                }
                throw failure;
            }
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
                                if("open".equals(reply.stage())) {
                                    modelExplanations.put(AnalysisWorkflow.role(reply.role()),
                                            V5RequestAssembler.object(reply.response().get("candidate_explanation")));
                                    modelOpenings.put(AnalysisWorkflow.role(reply.role()),(String)reply.response().get("text"));
                                }
                                return reply;
                            },
                            ()->{},draft->lease.set(java.util.Objects.requireNonNull(
                                    store.checkpoint(lease.get(),loaded.aliases(),draft))));
                    assertTrue(priorityAnswered,"P01 공통 질문 누락");
                    assertEquals(3,result.candidates().size());
                    assertTrue(AnalysisWorkflow.openingsComplete(result.candidates(),result.speeches()));
                    for(var speech:result.speeches()) assertEquals(modelOpenings.get(speech.get("role")),speech.get("message"));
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
                    lease.set(store.answer(owner,run,q.questionId(),"live-answer-"+step,answer).lease());
                    assertNotNull(lease.get());
                }
            }
            fail("질문 재개 상한 도달");
        } finally {
            long millis=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
            System.out.printf("LIVE_P01 provider=%s model=%s day=%s clockMode=%s answer=%s memo=%s attempts=%d returnedUsage=%d totalMillis=%d jsonObjectMode=%s%n",
                    provider.provider(),provider.model(),day,testDate.historical()?"HISTORICAL_REPLAY":"ACTUAL_DAY",mode,memoMode,Math.min(calls.get(),limit),metrics.size(),millis,provider.jsonObjectMode());
            System.out.printf("LIVE_OPEN_SUMMARY generationRoles=%d firstReviewReached=%d firstReviewAllow=%d firstGenerationAllow=%d generationAttempts=%d reviewAttempts=%d reviewErrors=%d readyMillis=%s%n",
                    openGeneration.size(),openReview.size(),firstReviewAllow.get(),firstGenerationAllow.get(),
                    openGeneration.values().stream().mapToInt(AtomicInteger::get).sum(),
                    openReview.values().stream().mapToInt(AtomicInteger::get).sum(),reviewErrors.get(),
                    readyMillis.get()<0?"NOT_READY":Long.toString(readyMillis.get()));
            for(var metric:metrics) System.out.printf("LIVE_USAGE millis=%d input=%s output=%s total=%s finishReason=%s outputState=%s%n",
                    metric.millis(),metric.input(),metric.output(),metric.total(),metric.finishReason(),metric.outputState());
        }
    }
}
