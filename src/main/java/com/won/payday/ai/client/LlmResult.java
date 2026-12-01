package com.won.payday.ai.client;

/**
 * 모델 호출 한 건의 결과. 사용량 미제공은 null이며 0으로 간주하지 않는다.
 * elapsedMillis는 SDK 내부 재시도와 대기 시간을 포함한 호출 소요 시간이다.
 */
public record LlmResult(
        String content,
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens,
        long elapsedMillis
) {
    @Override
    public String toString() {
        // record의 기본 toString에 모델 응답 본문이 노출되지 않도록 한다.
        return "LlmResult[promptTokens=" + promptTokens
                + ", completionTokens=" + completionTokens
                + ", totalTokens=" + totalTokens
                + ", elapsedMillis=" + elapsedMillis + "]";
    }
}
