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
