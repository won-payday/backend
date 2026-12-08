package com.won.payday.ai.client;

public interface LlmClient {
    /** 설정된 공급자 사용 가능 여부. 네트워크 호출/비밀값 조회를 수행하지 않는다. */
    default boolean enabled() {
        return true;
    }

    /** 테스트 대역은 기존 호출을 재사용한다. 실제 WAS 어댑터는 고객별 장부를 강제한다. */
    default void admitRequest(long owner) {}

    default LlmResult generateForCustomer(long owner, String systemPrompt, String userPrompt) {
        return generate(systemPrompt, userPrompt);
    }

    LlmResult generate(String systemPrompt, String userPrompt);
}
