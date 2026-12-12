package com.won.payday.ai.service;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.won.payday.ai.service.LiveAiReport.Scope.*;

class LiveAiCallPolicyTest {
    @Test void geminiUsesFiniteScopeDefaultsAndPermitsExplicitLowerBounds() {
        assertEquals(40,LiveAiCallPolicy.workflowLimit(Map.of(),"GEMINI",READY));
        assertEquals(40,LiveAiCallPolicy.workflowLimit(Map.of(),"GEMINI",ORIGINAL_EXECUTION));
        assertEquals(80,LiveAiCallPolicy.workflowLimit(Map.of(),"GEMINI",FULL));
        assertEquals(2,LiveAiCallPolicy.workflowLimit(Map.of(),"GEMINI",COMPARE_FIXTURE));
        assertEquals(60,LiveAiCallPolicy.workflowLimit(Map.of(LiveAiCallPolicy.WORKFLOW_LIMIT,"60"),"GEMINI",FULL));
        assertEquals(8,LiveAiCallPolicy.corpusLimit(Map.of(),"GEMINI",8));
    }

    @Test void openAiRequiresExplicitLimitAndRetainsExistingBounds() {
        for(var scope:LiveAiReport.Scope.values())
            assertThrows(IllegalArgumentException.class,()->LiveAiCallPolicy.workflowLimit(Map.of(),"OPENAI",scope));
        assertEquals(40,LiveAiCallPolicy.workflowLimit(Map.of(LiveAiCallPolicy.WORKFLOW_LIMIT,"40"),"OPENAI",FULL));
        assertEquals(10,LiveAiCallPolicy.workflowLimit(Map.of(LiveAiCallPolicy.WORKFLOW_LIMIT,"10"),"OPENAI",READY));
        assertEquals(2,LiveAiCallPolicy.workflowLimit(Map.of(LiveAiCallPolicy.WORKFLOW_LIMIT,"2"),"OPENAI",COMPARE_FIXTURE));
        assertThrows(IllegalArgumentException.class,()->LiveAiCallPolicy.workflowLimit(Map.of(LiveAiCallPolicy.WORKFLOW_LIMIT,"80"),"OPENAI",FULL));
        assertThrows(IllegalArgumentException.class,()->LiveAiCallPolicy.corpusLimit(Map.of(),"OPENAI",8));
        assertEquals(8,LiveAiCallPolicy.corpusLimit(Map.of(LiveAiCallPolicy.CORPUS_LIMIT,"8"),"OPENAI",8));
    }

    @Test void invalidOverridesAndUnknownProviderFailClosed() {
        for(String value:java.util.List.of("0","-1",""," 40","999999999999999999","81","35"))
            assertThrows(IllegalArgumentException.class,()->LiveAiCallPolicy.workflowLimit(Map.of(LiveAiCallPolicy.WORKFLOW_LIMIT,value),"GEMINI",FULL),value);
        assertThrows(IllegalArgumentException.class,()->LiveAiCallPolicy.workflowLimit(Map.of(LiveAiCallPolicy.WORKFLOW_LIMIT,"41"),"GEMINI",READY));
        assertThrows(IllegalArgumentException.class,()->LiveAiCallPolicy.workflowLimit(Map.of(LiveAiCallPolicy.WORKFLOW_LIMIT,"3"),"GEMINI",COMPARE_FIXTURE));
        assertThrows(IllegalArgumentException.class,()->LiveAiCallPolicy.workflowLimit(Map.of(),"OTHER",READY));
        assertThrows(IllegalArgumentException.class,()->LiveAiCallPolicy.corpusLimit(Map.of(LiveAiCallPolicy.CORPUS_LIMIT,"9"),"GEMINI",8));
        assertThrows(IllegalStateException.class,()->LiveAiCallPolicy.corpusLimit(Map.of(),"GEMINI",9));
    }
}
