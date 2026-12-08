package com.won.payday.ai.service;

import com.won.payday.ai.client.LlmResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LiveAiReportTest {
    @TempDir Path temp;
    private Map<String,String> approved() {
        var env=new HashMap<String,String>();
        env.put("PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER","GEMINI");
        env.put("PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER","GEMINI");
        env.put("PAYDAY_LIVE_AI_REPORT_SHA","a".repeat(40));
        env.put("GEMINI_API_KEY","synthetic-secret-never-export");
        return env;
    }
    private LiveAiReport open(Map<String,String> env) throws Exception {
        return LiveAiReport.openAt(temp.resolve("reports"),env,"GEMINI","synthetic-test","2026-11-25",
                "HISTORICAL_REPLAY","AVERAGE","BASELINE","synthetic",36);
    }
    private LiveAiReport openActual(Map<String,String> env) throws Exception {
        return LiveAiReport.openAt(temp.resolve("reports"),env,"GEMINI","synthetic-test","2026-12-08",
                "ACTUAL_DAY","AVERAGE","BASELINE","synthetic",36);
    }
    @Test void disabledDoesNotWriteAndRequiresExplicitApproval() throws Exception {
        try(var report=open(Map.of())) { assertFalse(report.enabled()); report.stage("ignored","ignored"); }
        assertFalse(Files.exists(temp.resolve("reports")));
        var env=approved(); env.put("CI","true");
        assertThrows(IllegalStateException.class,()->open(env));
        env.remove("CI");env.put("PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER","OPENAI");
        assertThrows(IllegalStateException.class,()->open(env));
        assertFalse(Files.exists(temp.resolve("reports")));
    }
    @Test void followupAndCommitRequireIndependentApproval() throws Exception {
        var env=approved();
        env.put("PAYDAY_LIVE_AI_REPORT_FOLLOWUP","true");
        assertThrows(IllegalStateException.class,()->open(env));
        env.put("PAYDAY_LIVE_AI_REPORT_FOLLOWUP_APPROVED_PROVIDER","OPENAI");
        assertThrows(IllegalStateException.class,()->open(env));
        env.put("PAYDAY_LIVE_AI_REPORT_FOLLOWUP_APPROVED_PROVIDER","GEMINI");
        assertThrows(IllegalStateException.class,()->LiveAiReport.openAt(temp.resolve("reports"),env,
                "GEMINI","synthetic-test","2026-11-25","HISTORICAL_REPLAY","AVERAGE","BASELINE","synthetic",35));
        try(var report=open(env)) { assertTrue(report.followup()); assertFalse(report.execute()); }
        assertFalse(LiveAiReport.executionRequested(env));
        env.put("PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER","GEMINI");
        assertTrue(LiveAiReport.executionRequested(env));
        env.put("PAYDAY_LIVE_AI_EXECUTION_DB_CONFIRM","payday_seed_review:DISPOSABLE");
        assertThrows(IllegalStateException.class,()->open(env)); // 역사 재현 커밋 금지
        try(var report=openActual(env)) {
            assertTrue(report.followup()); assertTrue(report.execute());
        }
        long directories;
        try(var files=Files.list(temp.resolve("reports"))) { directories=files.count(); }
        // 성공한 ACTUAL_DAY 입력에서 승인 조건을 각각 하나씩 제거한다.
        for (String key : java.util.List.of("PAYDAY_LIVE_AI_EXECUTION_DB_CONFIRM",
                "PAYDAY_LIVE_AI_REPORT_FOLLOWUP","PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER")) {
            String value=env.remove(key);
            assertTrue(LiveAiReport.executionRequested(env));
            assertThrows(IllegalStateException.class,()->openActual(env),key);
            env.put(key,value);
        }
        env.put("PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER","OPENAI");
        assertThrows(IllegalStateException.class,()->openActual(env));
        try(var files=Files.list(temp.resolve("reports"))) { assertEquals(directories,files.count()); }
    }

    @Test void geminiFullSafetyCapDoesNotRelaxApprovalOrAllowOpenAiOverflow() throws Exception {
        var env=approved();
        env.put("PAYDAY_LIVE_AI_REPORT_FOLLOWUP","true");
        assertThrows(IllegalStateException.class,()->LiveAiReport.openAt(temp.resolve("reports"),env,
                "GEMINI","synthetic-test","2026-11-25","HISTORICAL_REPLAY","AVERAGE","BASELINE","synthetic",80));
        env.put("PAYDAY_LIVE_AI_REPORT_FOLLOWUP_APPROVED_PROVIDER","GEMINI");
        try(var report=LiveAiReport.openAt(temp.resolve("reports"),env,
                "GEMINI","synthetic-test","2026-11-25","HISTORICAL_REPLAY","AVERAGE","BASELINE","synthetic",80)) {
            assertTrue(report.followup());
            assertFalse(report.execute());
        }
        assertThrows(IllegalStateException.class,()->LiveAiReport.openAt(temp.resolve("reports"),env,
                "GEMINI","synthetic-test","2026-11-25","HISTORICAL_REPLAY","AVERAGE","BASELINE","synthetic",81));
        for(String key:java.util.List.of("PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER",
                "PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER","PAYDAY_LIVE_AI_REPORT_FOLLOWUP_APPROVED_PROVIDER"))
            env.put(key,"OPENAI");
        assertThrows(IllegalStateException.class,()->LiveAiReport.openAt(temp.resolve("reports"),env,
                "OPENAI","synthetic-test","2026-11-25","HISTORICAL_REPLAY","AVERAGE","BASELINE","synthetic",80));
    }

    @Test void focusedScopesRequireApprovalAndNeverCommitFixture() throws Exception {
        var env=approved();
        env.put("PAYDAY_LIVE_AI_REPORT_SCOPE","ORIGINAL_EXECUTION");
        assertThrows(IllegalStateException.class,()->open(env));
        env.put("PAYDAY_LIVE_AI_REPORT_FOLLOWUP","true");
        assertThrows(IllegalStateException.class,()->open(env));
        env.put("PAYDAY_LIVE_AI_REPORT_FOLLOWUP_APPROVED_PROVIDER","GEMINI");
        try(var original=LiveAiReport.openAt(temp.resolve("reports"),env,"GEMINI","synthetic-test","2026-11-25",
                "HISTORICAL_REPLAY","AVERAGE","BASELINE","synthetic",15)) {
            assertEquals(LiveAiReport.Scope.ORIGINAL_EXECUTION,original.scope());
            assertFalse(original.execute());
        }
        env.put("PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER","GEMINI");
        env.put("PAYDAY_LIVE_AI_EXECUTION_DB_CONFIRM","payday_seed_review:DISPOSABLE");
        assertThrows(IllegalStateException.class,()->open(env));
        try(var original=openActual(env)) {
            assertEquals(LiveAiReport.Scope.ORIGINAL_EXECUTION,original.scope());
            assertTrue(original.execute());
        }
        env.put("PAYDAY_LIVE_AI_REPORT_SCOPE","COMPARE_FIXTURE");
        assertThrows(IllegalStateException.class,()->LiveAiReport.openAt(temp.resolve("reports"),env,
                "GEMINI","synthetic-test","2026-12-08","ACTUAL_DAY","AVERAGE","BASELINE","synthetic",2));
        env.remove("PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER");
        env.remove("PAYDAY_LIVE_AI_EXECUTION_DB_CONFIRM");
        assertThrows(IllegalStateException.class,()->open(env)); // fixture 상한은 정확히 2
        Path file;
        try(var fixture=LiveAiReport.openAt(temp.resolve("reports"),env,"GEMINI","synthetic-test","2026-11-25",
                "HISTORICAL_REPLAY","AVERAGE","BASELINE","synthetic",2)) {
            assertEquals(LiveAiReport.Scope.COMPARE_FIXTURE,fixture.scope());
            assertFalse(fixture.execute()); file=fixture.file();
        }
        assertTrue(Files.readString(file).contains("P01 아님"));
        env.put("PAYDAY_LIVE_AI_REPORT_SCOPE","TYPO");
        assertThrows(IllegalStateException.class,()->open(env));
        env.remove("PAYDAY_LIVE_AI_REPORT_SCOPE");
        try(var full=open(env)) { assertEquals(LiveAiReport.Scope.FULL,full.scope()); }
    }

    @Test void changedSelectionConservesPrincipalAndNeverInventsLines() {
        var cash=Map.of("lineId","cash","purpose","EXTRA_CASH_RESERVE","amountKrw",200_000L);
        var deposit=Map.of("lineId","sec","purpose","SECURITIES_DEPOSIT","timing","NOW","executionDate","2026-12-08","amountKrw",300_000L);
        var required=Map.of("lineId","required","purpose","LIVING_RESERVE","amountKrw",1_250_000L);
        Map<?,?> card=Map.of("validationStatus","VALID","lines",java.util.List.of(required,cash,deposit));
        var selected=LiveAiFollowup.choose(java.util.List.of(card),"2026-12-08").orElseThrow();
        assertEquals(100_000L,selected.delta());
        assertEquals(java.util.List.of("cash","sec"),selected.edits().stream().map(x->x.get("lineId")).toList());
        assertEquals(500_000L,selected.edits().stream().mapToLong(x->((Number)x.get("amountKrw")).longValue()).sum());
        assertEquals(300_000L,selected.edits().getFirst().get("amountKrw"));
        assertEquals(200_000L,selected.edits().getLast().get("amountKrw"));
        assertNull(selected.edits().getFirst().get("executionDate"));
        assertEquals("2026-12-08",selected.edits().getLast().get("executionDate"));
        assertTrue(LiveAiFollowup.choose(java.util.List.of(Map.of("validationStatus","VALID","lines",java.util.List.of(required,deposit))),"2026-12-08").isEmpty());
        var one=new HashMap<String,Object>(deposit); one.put("amountKrw",1L);
        assertTrue(LiveAiFollowup.choose(java.util.List.of(Map.of("validationStatus","VALID","lines",java.util.List.of(cash,one))),"2026-12-08").isEmpty());
        assertTrue(LiveAiFollowup.hasCompareFallback(Map.of("tradeoffs",java.util.List.of("AI 비교 설명을 생성하지 못해 서버 검산 결과를 표시합니다."))));
        assertFalse(LiveAiFollowup.hasCompareFallback(Map.of("tradeoffs",java.util.List.of("실행 전 확인"))));
    }

    @Test void originalSelectionContinuesWhenActualCandidatesHaveNoMixedEditableLines() {
        var cash=Map.of("lineId","cash","purpose","EXTRA_CASH_RESERVE","amountKrw",500_000L);
        var sec=Map.of("lineId","sec","purpose","SECURITIES_DEPOSIT","timing","NOW","executionDate","2026-12-08","amountKrw",500_000L);
        Map<?,?> cashOnly=Map.of("validationStatus","VALID","lines",java.util.List.of(cash));
        Map<?,?> depositOnly=Map.of("validationStatus","VALID","lines",java.util.List.of(sec));
        Map<?,?> invalid=Map.of("validationStatus","INVALID","lines",java.util.List.of(cash,sec));
        java.util.List<Map<?,?>> cards=java.util.List.of(cashOnly,depositOnly,invalid);
        assertTrue(LiveAiFollowup.choose(cards,"2026-12-08").isEmpty());
        assertEquals(depositOnly,LiveAiFollowup.chooseOriginal(cards,"2026-12-08").orElseThrow());
        assertEquals(sec,LiveAiFollowup.directDeposit(LiveAiFollowup.rows(depositOnly.get("lines")),"2026-12-08").orElseThrow());
        assertEquals(cashOnly,LiveAiFollowup.chooseOriginal(cards,"2026-12-09").orElseThrow());
        assertTrue(LiveAiFollowup.directDeposit(LiveAiFollowup.rows(cashOnly.get("lines")),"2026-12-08").isEmpty());
        assertTrue(LiveAiFollowup.chooseOriginal(java.util.List.of(invalid),"2026-12-08").isEmpty());
    }

    @Test void modelFallbackIsNotRealAcceptance() {
        assertTrue(LiveAiFollowup.acceptedOpinion(Map.of("challenge_source","MODEL_AUTHORED","reply_source","MODEL_AUTHORED"),4));
        assertFalse(LiveAiFollowup.acceptedOpinion(Map.of("challenge_source","MODEL_AUTHORED","reply_source","SERVER_MODEL_ERROR"),4));
        assertFalse(LiveAiFollowup.acceptedOpinion(Map.of("challenge_source","MODEL_AUTHORED","reply_source","MODEL_AUTHORED"),3));
        assertFalse(LiveAiFollowup.acceptedOpinion(Map.of("challenge_source","MODEL_SELECTED","reply_source","MODEL_SELECTED"),4));
    }

    @Test void recordsActualTextEscapedAndRedactedWithoutOverwrite() throws Exception {
        Path file;
        try(var report=open(approved())) {
            file=report.file();
            report.secret("synthetic-jwt-token");
            int id=report.beginCall("common.analyze","<script>alert(1)</script>","synthetic-secret-never-export");
            report.endCall(id,new LlmResult("{\"content\":\"synthetic-jwt-token\"}",24,5,29,10));
            // 큰 실제 요청과 같은 모양의 데이터도 전체 HTML 문자열을 만들지 않고 기록한다.
            report.stage("대형 합성 입출력","<tag> & ".repeat(50_000)+"late-secret-only-for-test");
            // 뒤늦게 알려진 비밀도 파일에 기록하기 직전에 모든 이전 항목에서 제거한다.
            report.secret("late-secret-only-for-test");
            report.stage("READY","VALID"); report.complete();
        }
        String html=Files.readString(file);
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"));
        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("synthetic-secret-never-export"));
        assertFalse(html.contains("synthetic-jwt-token"));
        assertTrue(html.contains("TEST STEPS PASSED"));
        assertTrue(html.contains("total=29"));
        assertTrue(html.contains("VALID"));
        assertTrue(html.contains("&lt;tag&gt; &amp; ".repeat(50_000)+"[REDACTED]"));
        assertFalse(html.contains("late-secret-only-for-test"));
        try(var second=open(approved())) {
            assertNotEquals(file,second.file());
            int id=second.beginCall("dooji.prepare","system","user");
            second.failedCall(id,new com.won.payday.global.exception.BusinessException(
                    com.won.payday.global.exception.ErrorCode.AI_CALL_FAILED,"never-record-provider-message"));
            assertFalse(second.followup());
        }
        assertEquals(html,Files.readString(file));
        try(var stream=Files.list(temp.resolve("reports"))) {
            var secondFile=stream.filter(p->!p.equals(file.getParent())).findFirst().orElseThrow().resolve("report.html");
            String failed=Files.readString(secondFile);
            assertTrue(failed.contains("errorCode=AI_CALL_FAILED"));
            assertFalse(failed.contains("never-record-provider-message"));
            assertTrue(failed.contains("UNKNOWN"));
        }
    }
}
