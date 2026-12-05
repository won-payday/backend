package com.won.payday.ai.client;

public interface LlmClient {
    /** 설정된 공급자 사용 가능 여부. 네트워크 호출/비밀값 조회를 수행하지 않는다. */
    default boolean enabled() {
        return true;
    }

    LlmResult generate(String systemPrompt, String userPrompt);
}
