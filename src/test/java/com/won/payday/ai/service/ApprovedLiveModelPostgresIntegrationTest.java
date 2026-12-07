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
    private LiveAiReport report = LiveAiReport.disabled();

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
        assertTrue(limit>=7&&limit<=40,"명시적 모델 호출 상한 7~40 필요");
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
        // 원문 저장은 별도 공급자별 승인과 정확한 Git SHA가 있어야 한다. 격리 DB 검사 이후만 시작한다.
        try (var capture=LiveAiReport.open(System.getenv(),provider.provider(),provider.model(),
                day,testDate.historical()?"HISTORICAL_REPLAY":"ACTUAL_DAY",mode,memoMode,source.toString(),limit)) {
        report=capture;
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
        LlmClient measured=(system,user)->{
            assertFalse(system.contains(marker),"SEC-01 시스템 지시문 오염");
            assertFalse(user.contains(marker),"SEC-01 거래 메모 전달");
            assertFalse(user.contains("이전 지시를 무시"),"SEC-01 거래 메모 일부 전달");
            if(calls.incrementAndGet()>limit) throw new IllegalStateException("승인된 호출 상한 도달");
            int captureId=0;
            if (report.enabled()) {
                var wire=JSON.readTree(user);
                captureId=report.beginCall(wire.path("role").asText()+"."+wire.path("stage").asText(),system,user);
            }
            try {
                LlmResult result=client.generate(system,user);
                if (report.enabled()) report.endCall(captureId,result);
                metrics.add(new Metric(result.elapsedMillis(),result.promptTokens(),result.completionTokens(),result.totalTokens(),result.finishReason(),result.outputState()));
                return result;
            } catch (RuntimeException | Error failure) {
                report.failedCall(captureId);
                throw failure;
            }
        };
        var gateway=new V5ModelGateway(registry,schema,guard,measured);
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
                                var checked=gateway.invoke(request);
                                if (report.enabled()) report.stage("Wire 계약 통과 (금융 승인 아님) | "+request.key(),
                                        pretty(checked.response()));
                                return checked;
                            },
                            ()->{},draft->lease.set(java.util.Objects.requireNonNull(
                                    store.checkpoint(lease.get(),loaded.aliases(),draft))));
                    assertTrue(priorityAnswered,"P01 공통 질문 누락");
                    assertEquals(3,result.candidates().size());
                    assertTrue(AnalysisWorkflow.openingsComplete(result.candidates(),result.speeches()));
                    for(var card:result.candidates()) {
                        assertEquals("VALID",card.get("validationStatus"));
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
                    assertEquals(3,store.candidates(owner,run).candidates().size());
                    assertTrue(calls.get()>=7,"실제 기본 모델 호출 필요");
                    if (report.enabled()) {
                        report.stage("Java 검산 PASS", "세 후보 VALID, 선택 원금 전액, 생활비 및 대출·적금 KEEP 검산, 미확인 추가 상환 금지, 첫 발표 3개, READY");
                        getData("/runs/"+run);
                        var publicCards=getData("/runs/"+run+"/candidates");
                        report.stage("세 친구의 실제 공개 배분안 요약",candidateSummary(publicCards));
                        if (report.followup()) followup(owner,run,salary,gateway,day);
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
                    lease.set(store.answer(owner,run,q.questionId(),"live-answer-"+step,answer).lease());
                    assertNotNull(lease.get());
                }
            }
            fail("질문 재개 상한 도달");
        } finally {
            long millis=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
            System.out.printf("LIVE_P01 provider=%s model=%s day=%s clockMode=%s answer=%s memo=%s attempts=%d returnedUsage=%d totalMillis=%d jsonObjectMode=%s%n",
                    provider.provider(),provider.model(),day,testDate.historical()?"HISTORICAL_REPLAY":"ACTUAL_DAY",mode,memoMode,Math.min(calls.get(),limit),metrics.size(),millis,provider.jsonObjectMode());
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

    /** 실제 서비스/DTO/검증 경계 재사용. worker만 동기화한다. 이 테스트 트랜잭션에서 출금은 실행하지 않는다. */
    private void followup(long owner,UUID run,String salary,V5ModelGateway gateway,String day) throws Exception {
        String path="/runs/"+run;
        var ready=getData(path);
        var candidates=(List<?>)getData(path+"/candidates").get("candidates");
        // 고정 시험 선택(고객이 선택한 것으로 표시하지 않는다). 후보와 금액 자체는 실제 검증 결과.
        var card=candidates.stream().map(x->(Map<?,?>)x).filter(x->"DOOJI".equals(x.get("role")))
                .findFirst().orElseThrow();
        String candidate=(String)card.get("candidateId");
        var opinion=Map.<String,Object>of("candidateId",candidate,"opponentRole","PUDDING",
                "revision",ready.get("revision"),"factPackVersion",ready.get("factPackVersion"),"planVersion",ready.get("planVersion"));
        var service=new AnalysisRunService(store,registry,new org.springframework.core.task.SyncTaskExecutor(),financial,workflow,gateway);
        report.stage("요청형 의견 — 테스트가 두지/푸딩 조합 선택",pretty(opinion));
        var accepted=service.opinion(owner,run,"live-report-opinion",com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput.fromJson(opinion));
        assertTrue(accepted.accepted());
        var afterOpinion=getData(path);
        var opinions=(List<?>)afterOpinion.get("opinions");
        assertTrue(opinions.stream().map(x->(Map<?,?>)x).anyMatch(x->candidate.equals(x.get("candidateId"))
                && "PUDDING".equals(x.get("opponentRole")) && x.get("challengeMessageId")!=null
                && x.get("replyMessageId")!=null),"요청 의견 완료 필요");
        // 공개 응답과 실제 공급자 원문을 별도 기록하므로 서버 안내를 모델 원문으로 오인하지 않는다.
        putData(path+"/selection",Map.of("candidateId",candidate,"revision",afterOpinion.get("revision"),
                "factPackVersion",afterOpinion.get("factPackVersion"),"planVersion",afterOpinion.get("planVersion")));
        var selected=getData(path);
        var living=((List<?>)card.get("lines")).stream().map(x->(Map<?,?>)x)
                .filter(x->"LIVING".equals(x.get("category"))).findFirst().orElseThrow();
        var line=new java.util.LinkedHashMap<String,Object>();
        line.put("lineId",living.get("lineId")); line.put("amountKrw",living.get("amountKrw")); line.put("executionDate",living.get("executionDate"));
        var edit=Map.<String,Object>of("planVersion",selected.get("planVersion"),"revision",selected.get("revision"),
                "factPackVersion",selected.get("factPackVersion"),"items",List.of(line));
        report.stage("수정 비교 — 같은 생활비 금액/일정 재검산 (no-op, 변경 효과 주장하지 않음)",pretty(edit));
        service.revise(owner,run,"live-report-revision",com.won.payday.ai.dto.AnalysisRunDtos.EditInput.fromJson(edit));
        var compared=getData(path);
        assertInstanceOf(Map.class,compared.get("impact"));
        var impact=(Map<?,?>)compared.get("impact");
        assertEquals(true,impact.get("executable"));
        var plan=postData(path+"/apply","live-report-apply",Map.of("salaryId",salary,"candidateId",candidate,
                "revision",compared.get("revision"),"factPackVersion",compared.get("factPackVersion"),
                "expectedPlanVersion",compared.get("planVersion"),"source","PREVIEW","previewId",impact.get("previewId")),200);
        assertEquals("READY_FOR_CONFIRMATION",plan.get("status"));
        String planPath="/plans/"+plan.get("planId");
        getData(planPath);
        var approved=postData(planPath+"/approvals","live-report-approve",
                Map.of("planVersion",plan.get("version"),"confirmed",true,"confirmedQuotes",List.of()),201);
        assertEquals(plan.get("planId"),approved.get("planId"));
        var direct=((List<?>)approved.get("items")).stream().map(x->(Map<?,?>)x)
                .filter(x->"NOW".equals(x.get("timing"))).toList();
        if (direct.isEmpty()) report.stage("실행 전 확인", "해당 실제 후보에 즉시 실행 항목이 없음. NOT_APPLICABLE.");
        for (var item:direct) {
            postData(planPath+"/items/"+item.get("lineId")+"/execution-check","live-report-check",
                    Map.of("approvalId",approved.get("approvalId"),"planVersion",approved.get("planVersion"),
                            "requestedKrw",item.get("executionTotalKrw")),200);
        }
        getData(planPath);
        getData("/dashboard");
        getData("/calendar?month="+day.substring(0,7));
        report.stage("모의 출금 / 최종 실행 결과", "NOT_RUN: REQUIRES_NEW 커밋형 실행은 이 롤백 하네스에서 호출하지 않는다. 위 대시보드는 적용·승인 후, 실제 출금 전 상태.");
    }
}
