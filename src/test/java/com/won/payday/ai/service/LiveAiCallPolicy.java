package com.won.payday.ai.service;

import java.util.Map;

/** 로컬 실호출 하네스의 공급자별 전송 상한. 운영 WAS의 비용/트래픽 제한이 아니다. */
final class LiveAiCallPolicy {
    private LiveAiCallPolicy() {}
    static final String WORKFLOW_LIMIT="PAYDAY_LIVE_AI_MAX_CALLS";
    static final String CORPUS_LIMIT="PAYDAY_LIVE_AI_REVIEW_CORPUS_MAX_CALLS";
    private static final int CORPUS_CASES=8;

    private static boolean gemini(String provider) {
        return switch(provider) {
            case "GEMINI" -> true;
            case "OPENAI" -> false;
            default -> throw new IllegalArgumentException("지원하지 않는 실호출 공급자");
        };
    }

    private static int max(LiveAiReport.Scope scope,boolean gemini) {
        return switch(scope) {
            case READY, ORIGINAL_EXECUTION -> 40;
            case FULL -> gemini?80:40;
            case COMPARE_FIXTURE -> 2;
        };
    }

    static boolean validWorkflowLimit(LiveAiReport.Scope scope,String provider,int limit) {
        int minimum=switch(scope) {
            case READY, ORIGINAL_EXECUTION -> 10;
            case FULL -> 36;
            case COMPARE_FIXTURE -> 2;
        };
        return limit>=minimum && limit<=max(scope,gemini(provider));
    }

    private static int explicitOrDefault(Map<String,String> env,String key,boolean gemini,int defaultValue) {
        String value=env.get(key);
        // 무료 티어 사용 여부는 실행자가 확인한다. Gemini의 기본값은 비용 승인값이 아니라 안전 상한이다.
        if(value==null && gemini) return defaultValue;
        if(value==null || !value.matches("[1-9][0-9]*"))
            throw new IllegalArgumentException(key+"에 명시적 양의 정수 상한 필요");
        try { return Integer.parseInt(value); }
        catch(NumberFormatException invalid) { throw new IllegalArgumentException(key+" 상한 범위 오류"); }
    }

    static int workflowLimit(Map<String,String> env,String provider,LiveAiReport.Scope scope) {
        boolean gemini=gemini(provider);
        int limit=explicitOrDefault(env,WORKFLOW_LIMIT,gemini,max(scope,gemini));
        if(!validWorkflowLimit(scope,provider,limit))
            throw new IllegalArgumentException("공급자·검증 범위별 실호출 상한 불일치");
        return limit;
    }

    static int corpusLimit(Map<String,String> env,String provider,int caseCount) {
        if(caseCount!=CORPUS_CASES)
            throw new IllegalStateException("승인된 합성 의미 검토 사례 수 불일치");
        int limit=explicitOrDefault(env,CORPUS_LIMIT,gemini(provider),CORPUS_CASES);
        if(limit!=CORPUS_CASES)
            throw new IllegalArgumentException("합성 의미 검토는 정확히 8회");
        return limit;
    }
}
