package com.won.payday.ai.service;

import com.won.payday.ai.client.LlmResult;
import com.won.payday.ai.dto.AnalysisRunDtos;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LiveAiOutputTraceTest {
    @TempDir Path temp;

    private Map<String,String> approved() {
        var env=new HashMap<String,String>();
        env.put("PAYDAY_APPROVED_LIVE_AI_TEST","true");
        env.put("PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER","OPENAI");
        env.put("PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER","OPENAI");
        env.put("PAYDAY_LIVE_AI_REPORT_SHA","a".repeat(40));
        env.put("OPENAI_API_KEY","synthetic-secret-never-export");
        return env;
    }

    @Test void disabledByDefaultAndDoesNotCreateFiles() throws Exception {
        var env=approved();
        env.remove("PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER");
        try(var trace=LiveAiOutputTrace.openAt(temp.resolve("trace"),env,"OPENAI","gpt-test")) {
            assertFalse(trace.enabled());
            assertNull(trace.file());
        }
        assertFalse(Files.exists(temp.resolve("trace")));
    }

    @Test void recordsExactModelResponseAndShownQuestionWithoutPromptsOrSecrets() throws Exception {
        var env=approved();
        Path root=temp.resolve("trace");
        Path file;
        try(var trace=LiveAiOutputTrace.openAt(root,env,"OPENAI","gpt-test")) {
            assertTrue(trace.enabled());
            trace.response("wibee","open",2,false,new LlmResult(
                    "{\"text\":\"여유금을 먼저 챙길게.\",\"candidate_explanation\":{}}",12,4,16,100));
            trace.question(new AnalysisRunDtos.Question("synthetic-id","dooji","LOCAL_PREFERENCE",
                    "추가 여유금은 어느 정도 남길까요?",List.of(),
                    List.of(new AnalysisRunDtos.QuestionOption("option-id","평균 기준",200000L)),false,true,false),
                    "OPTION: 평균 기준 (200000원)");
            file=trace.file();
        }
        String content=Files.readString(file);
        assertTrue(content.contains("여유금을 먼저 챙길게."));
        assertTrue(content.contains("추가 여유금은 어느 정도 남길까요?"));
        assertTrue(content.contains("OPTION: 평균 기준 (200000원)"));
        assertTrue(content.contains("\"sha\":\""+"a".repeat(40)+"\""));
        assertFalse(content.contains("synthetic-secret-never-export"));
        assertFalse(content.contains("system prompt"));
        assertFalse(content.contains("User JSON"));
    }

    @Test void rejectsMismatchedProviderAndCi() throws Exception {
        var env=approved();
        env.put("PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER","GEMINI");
        assertThrows(IllegalStateException.class,()->LiveAiOutputTrace.openAt(temp.resolve("trace"),env,"OPENAI","gpt-test"));
        env.put("PAYDAY_LIVE_AI_REPORT_APPROVED_PROVIDER","OPENAI");
        env.put("CI","true");
        assertThrows(IllegalStateException.class,()->LiveAiOutputTrace.openAt(temp.resolve("trace"),env,"OPENAI","gpt-test"));
        assertFalse(Files.exists(temp.resolve("trace")));
    }
}
