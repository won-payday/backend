package com.won.payday.mydata.service;

import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.mydata.dto.MydataDtos.Institution;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TermsCatalogTest {
    private MockMydataPolicy policy(String version) {
        var policy=mock(MockMydataPolicy.class);
        when(policy.enabled()).thenReturn(true);
        when(policy.termsVersion()).thenReturn(version);
        when(policy.validitySeconds()).thenReturn(86400L);
        when(policy.required(Institution.BANK)).thenReturn(Set.of("ACCOUNT","TRANSACTION","LOAN"));
        when(policy.required(Institution.CARD)).thenReturn(Set.of("ACCOUNT","TRANSACTION","BILL"));
        when(policy.required(Institution.SECURITIES)).thenReturn(Set.of("ACCOUNT","TRANSACTION","HOLDING"));
        return policy;
    }

    @Test
    @DisplayName("새 약관의 실제 AI는 등록표에서 승인한 OpenAI 조합만 허용한다")
    void rejectsDifferentOrUnapprovedProvider() {
        var policy=policy("demo-v2");
        var prompts=mock(V5PromptRegistry.class);
        assertThrows(IllegalStateException.class,()->new TermsCatalog(policy,true,"gemini","",prompts));
        assertThrows(IllegalStateException.class,()->new TermsCatalog(policy,true,"openai","gpt-test",prompts));
        when(prompts.permitsProvider("openai","gpt-test")).thenReturn(true);
        assertTrue(new TermsCatalog(policy,true,"openai","gpt-test",prompts).enforced());
    }

    @Test
    @DisplayName("격리 무호출 검증 및 기존 약관 OFF는 AI 승인 변경 없이 유지한다")
    void preservesOfflineAndLegacy() {
        var prompts=mock(V5PromptRegistry.class);
        assertTrue(new TermsCatalog(policy("demo-v2"),true,"none","",prompts).enforced());
        assertFalse(new TermsCatalog(policy("demo-v1"),false,"gemini","",prompts).enforced());
        verifyNoInteractions(prompts);
    }
}
