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
                "HISTORICAL_REPLAY","AVERAGE","BASELINE","synthetic",20);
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
                "GEMINI","synthetic-test","2026-11-25","HISTORICAL_REPLAY","AVERAGE","BASELINE","synthetic",19));
        try(var report=open(env)) { assertTrue(report.followup()); assertFalse(report.execute()); }
        env.put("PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER","GEMINI");
        assertThrows(IllegalStateException.class,()->open(env));
        env.put("PAYDAY_LIVE_AI_EXECUTION_DB_CONFIRM","payday_seed_review:DISPOSABLE");
        assertThrows(IllegalStateException.class,()->open(env)); // 역사 재현 커밋 금지
        env.put("PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER","OPENAI");
        assertThrows(IllegalStateException.class,()->LiveAiReport.openAt(temp.resolve("reports"),env,
                "GEMINI","synthetic-test","2026-12-08","ACTUAL_DAY","AVERAGE","BASELINE","synthetic",20));
        env.put("PAYDAY_LIVE_AI_REPORT_EXECUTE_APPROVED_PROVIDER","GEMINI");
        try(var report=LiveAiReport.openAt(temp.resolve("reports"),env,
                "GEMINI","synthetic-test","2026-12-08","ACTUAL_DAY","AVERAGE","BASELINE","synthetic",20)) {
            assertTrue(report.followup()); assertTrue(report.execute());
        }
        env.remove("PAYDAY_LIVE_AI_REPORT_FOLLOWUP");
        assertThrows(IllegalStateException.class,()->open(env));
    }

    @Test void changedSelectionConservesPrincipalAndNeverInventsLines() {
        var cash=Map.of("lineId","cash","purpose","EXTRA_CASH_RESERVE","amountKrw",200_000L);
        var deposit=Map.of("lineId","sec","purpose","SECURITIES_DEPOSIT","timing","NOW","executionDate","2026-12-08","amountKrw",300_000L);
        var required=Map.of("lineId","required","purpose","LIVING_RESERVE","amountKrw",1_250_000L);
        Map<?,?> card=Map.of("validationStatus","VALID","lines",java.util.List.of(required,cash,deposit));
        var selected=LiveAiFollowup.choose(java.util.List.of(card)).orElseThrow();
        assertEquals(100_000L,selected.delta());
        assertEquals(java.util.List.of("cash","sec"),selected.edits().stream().map(x->x.get("lineId")).toList());
        assertEquals(500_000L,selected.edits().stream().mapToLong(x->((Number)x.get("amountKrw")).longValue()).sum());
        assertEquals(300_000L,selected.edits().getFirst().get("amountKrw"));
        assertEquals(200_000L,selected.edits().getLast().get("amountKrw"));
        assertNull(selected.edits().getFirst().get("executionDate"));
        assertEquals("2026-12-08",selected.edits().getLast().get("executionDate"));
        assertTrue(LiveAiFollowup.choose(java.util.List.of(Map.of("validationStatus","VALID","lines",java.util.List.of(required,deposit)))).isEmpty());
        var one=new HashMap<String,Object>(deposit); one.put("amountKrw",1L);
        assertTrue(LiveAiFollowup.choose(java.util.List.of(Map.of("validationStatus","VALID","lines",java.util.List.of(cash,one)))).isEmpty());
        assertTrue(LiveAiFollowup.hasCompareFallback(Map.of("tradeoffs",java.util.List.of("AI 비교 설명을 생성하지 못해 서버 검산 결과를 표시합니다."))));
        assertFalse(LiveAiFollowup.hasCompareFallback(Map.of("tradeoffs",java.util.List.of("실행 전 확인"))));
    }

    @Test void recordsActualTextEscapedAndRedactedWithoutOverwrite() throws Exception {
        Path file;
        try(var report=open(approved())) {
            file=report.file();
            report.secret("synthetic-jwt-token");
            int id=report.beginCall("common.analyze","<script>alert(1)</script>","synthetic-secret-never-export");
            report.endCall(id,new LlmResult("{\"content\":\"synthetic-jwt-token\"}",24,5,29,10));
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
        try(var second=open(approved())) {
            assertNotEquals(file,second.file());
            int id=second.beginCall("dooji.prepare","system","user");
            second.failedCall(id);
            assertFalse(second.followup());
        }
        assertEquals(html,Files.readString(file));
    }
}
