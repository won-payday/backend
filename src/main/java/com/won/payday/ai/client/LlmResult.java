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
        long elapsedMillis,
        FinishReason finishReason
) {
    /** 공급자 원문을 로그에 반사하지 않는 고정 종료 사유. */
    public enum FinishReason {
        STOP, LENGTH, FILTERED, REFUSED, TOOL_CALL, OTHER, UNKNOWN;

        public static FinishReason fromProvider(String value) {
            if (value == null || value.isBlank()) return UNKNOWN;
            return switch (value.trim().toUpperCase(java.util.Locale.ROOT)) {
                case "STOP", "END_TURN" -> STOP;
                case "LENGTH", "MAX_TOKENS", "MAX_OUTPUT_TOKENS" -> LENGTH;
                case "CONTENT_FILTER", "SAFETY", "RECITATION", "BLOCKLIST",
                        "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY", "IMAGE_PROHIBITED_CONTENT" -> FILTERED;
                case "REFUSAL", "REFUSED" -> REFUSED;
                case "TOOL_CALLS", "FUNCTION_CALL", "MALFORMED_FUNCTION_CALL",
                        "UNEXPECTED_TOOL_CALL", "TOO_MANY_TOOL_CALLS" -> TOOL_CALL;
                default -> OTHER;
            };
        }
    }
    /** 응답 원문 없는 형태/사용량 진단. 토큰 0만으로 유효 JSON을 거절하지 않는다. */
    public enum OutputState { EMPTY, ZERO_REPORTED, TEXT }

    public OutputState outputState() {
        if (content == null || content.isBlank()) return OutputState.EMPTY;
        return Integer.valueOf(0).equals(completionTokens) ? OutputState.ZERO_REPORTED : OutputState.TEXT;
    }

    public LlmResult(String content,Integer promptTokens,Integer completionTokens,Integer totalTokens,long elapsedMillis) {
        this(content,promptTokens,completionTokens,totalTokens,elapsedMillis,FinishReason.UNKNOWN);
    }
    public LlmResult {
        if (finishReason == null) finishReason = FinishReason.UNKNOWN;
    }

    @Override
    public String toString() {
        // record의 기본 toString에 모델 응답 본문이 노출되지 않도록 한다.
        return "LlmResult[promptTokens=" + promptTokens
                + ", completionTokens=" + completionTokens
                + ", totalTokens=" + totalTokens
                + ", elapsedMillis=" + elapsedMillis + ", finishReason=" + finishReason + "]";
    }
}
