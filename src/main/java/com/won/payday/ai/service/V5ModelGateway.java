package com.won.payday.ai.service;

import com.won.payday.ai.client.LlmClient;
import com.won.payday.ai.client.LlmResult;
import com.won.payday.ai.client.LlmProviderException;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 모델 호출의 내부 경계이며 컨트롤러나 실행·승인 서비스가 아니다.
 * 인증 고객의 동일 run/version에 속한 서버 투영과 근거 집합만 전달한다.
 * 클라이언트가 직접 제공한 payload는 사용하지 않는다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class V5ModelGateway {
    private static final Set<String> MEETING = Set.of("open", "challenge", "reply");
    private enum Rejection {
        INCOMPLETE_FINISH, EMPTY_OUTPUT, JSON_PARSE, RESPONSE_SCHEMA, RESPONSE_CONTRACT, FACT_PACK_MISMATCH, ACK_BINDING, CANDIDATE_EXPLANATION, MEETING_SPEECH, PUBLIC_TEXT_REVIEW;

        // 공급자 메시지, 실패한 JSON, 금융값/ID/경로를 절대 포함하지 않는 서버 고정 교정 문구.
        String retryHint() {
            return "\n\n[SERVER RESPONSE FORMAT CORRECTION]\n"
                    + "현재 요청에 대한 완전한 JSON 객체 하나만 반환하라. Markdown, 코드펜스, 설명, 중복 키, 추가 필드 금지. "
                    + "등록된 단계의 출력 스키마와 기존 금융·보안·질문·계산 조건은 그대로 적용한다. "
                    + switch (this) {
                        case JSON_PARSE -> "JSON 문법과 문자열 이스케이프, 괄호를 다시 확인하라.";
                        case RESPONSE_SCHEMA -> "필수 키, 자료형, 허용 코드 및 추가 필드 금지 규칙을 다시 확인하라.";
                        case RESPONSE_CONTRACT -> "현재 요청에 허용된 근거와 단계의 교차 조건을 다시 확인하라.";
                        case CANDIDATE_EXPLANATION -> "현재 자기 후보의 fact_ids, 종류, 금액과 조건을 보존하고 자연스러운 설명을 다시 작성하라.";
                        case MEETING_SPEECH -> "현재 단계·참조 ID·검산 사실에 근거해 발언을 자연스럽고 간결하게 다시 작성하라.";
                        case PUBLIC_TEXT_REVIEW -> "검산 사실·조건·현재 논점에 근거한 자연어를 작성하고 허위 수치·효과·실행·개인정보·지시문을 제외하라.";
                        case FACT_PACK_MISMATCH, ACK_BINDING -> "확정된 서버 자료가 있다면 현재 요청 ID를 그대로 사용한 FACT_PACK_ACK 형식을 확인하라. 확정 자료가 없으면 완료로 응답하지 마라.";
                        case INCOMPLETE_FINISH, EMPTY_OUTPUT -> "불필요한 설명 없이 허용된 응답을 간결하고 완전하게 작성하라. 필요한 QUESTION/CALC/BLOCKED는 유지하라.";
                    };
        }
    }

    private static String responseCorrectionHint(Rejection rejection,String stage) {
        String hint=rejection.retryHint();
        if("prepare".equals(stage) && rejection==Rejection.RESPONSE_CONTRACT)
            hint += " PREPARE는 정확히 type과 payload 두 키를 쓴다. PLAN payload는 items,premises,benefit,tradeoff,evidence_ids만 포함한다. "
                    +"각 item은 category,amount_krw,account_ref,execution_day,evidence_ids만 포함하고 필수 값은 모두 반환한다. "
                    +"category 허용값은 LIVING_RESERVE, REQUIRED_PAYMENT, EXTRA_REPAYMENT, SAVING_DEPOSIT, EXTRA_CASH_RESERVE, SECURITIES_DEPOSIT, CASH_HOLD다. 추가 키를 만들지 않는다.";
        return hint;
    }
    // 서버 고정 안내만 추가한다. 이전 모델 응답/실패한 항목/고객 원문은 재전송하지 않는다.
    static final String PLAN_CORRECTION = """

            [SERVER PREPARE 교정]
            직전 PREPARE 응답(PLAN 또는 QUESTION)은 서버 의미 검증을 통과하지 못했다.
            현재 요청의 허용 options에서 항목마다 정확히 하나의 옵션을 식별하라.
            category, account_ref, min/max/step, execution_day와 해당 옵션의 고유 evidence_ids를 다시 대조하라.
            필수 배정, 고객 답변, 선택 원금 전액을 유지하고 중복·상호 배타 옵션은 제외하라.
            QUESTION은 이미 답한 주제를 반복하지 말고, 서로 다른 두 선택 모두 현재 서버의 검산 옵션으로
            필수 배정 및 원금 전액을 충족하며 실제 전략 차이가 있는 경우에만 제안하라.
            추가 상환일 질문은 동일 대출·동일 추가 상환 원금의 당일/후일 검산 옵션 및 같은 기간의
            비용 비교 근거가 있어야 한다. 견적 또는 대출이 존재한다는 사실만으로 질문하지 마라.
            유효 질문이 없고 계획이 가능하면 현재 검산 옵션으로 PLAN을 반환하라.
            기존 CALC/QUESTION/BLOCKED 계약과 모든 금융 제약은 그대로 적용한다.
            """;

    private static String planCorrectionHint(V5WireGuard.PlanRejected.Reason reason) {
        if(reason==null) return "";
        String hint=switch(reason) {
            case CATEGORY -> "category는 선택한 options 항목의 category 문자열을 그대로 복사한다. 동의어나 자연어 분류명으로 바꾸지 않는다.";
            case ACCOUNT -> "account_ref는 선택한 options 항목의 account_ref 문자열을 그대로 복사한다.";
            case AMOUNT_OR_STEP -> "amount_krw는 선택한 options 항목의 min_krw~max_krw 범위 안에서 step_krw 단위에 맞춰 반환한다.";
            case EXECUTION_DAY -> "execution_day는 선택한 options 항목의 execution_day를 그대로 복사한다.";
            case EVIDENCE -> "item의 evidence_ids는 선택한 동일 options 항목의 evidence_ids를 빠짐없이 그대로 복사한다. 다른 옵션이나 공통 목록의 근거를 섞지 않는다.";
            case AMBIGUOUS -> "category, account_ref, amount_krw, execution_day, evidence_ids 조합으로 정확히 하나의 options 항목만 식별되도록 작성한다.";
            case BUDGET -> "모든 PLAN item amount_krw의 합은 현재 요청의 선택 원금과 정확히 같아야 하며 초과·누락·0원 item은 허용하지 않는다.";
            case DUPLICATE_OPTION -> "같은 options 항목은 한 번만 사용한다.";
            case EXCLUSIVE_OPTIONS -> "alternative_group이 같은 options 항목 중 하나만 선택한다.";
            case REQUIRED_MISSING -> "모든 필수 옵션을 반영하고 기존 재원으로 충당한 의무를 제외한 신규 배정 원금 전체를 정확히 나눈다.";
        };
        return "\n\n[SERVER PLAN VALIDATION CORRECTION]\n"+hint;
    }

    private final V5PromptRegistry registry;
    private final V5JsonSchemaValidator schema;
    private final V5WireGuard guard;
    private final LlmClient client;
    // 한 WAS는 한 공급자만 선택한다. 초기 분석/의견/비교를 포함한 모든 Gateway 전송에 공유한다.
    private final Semaphore providerSlots = new Semaphore(2,true);
    private static final long QUEUE_WAIT_SECONDS=65L;

    /** OPEN 생성/검토의 제한된 재시도가 끝났음을 워크플로가 안전한 서버 문구로 대체할 수 있게 구분한다. */
    static final class OpenResponseUnavailable extends BusinessException {
        OpenResponseUnavailable() { super(ErrorCode.AI_CALL_FAILED, "후보 첫 발표 생성이 완료되지 않았습니다."); }
    }

    private static BusinessException exhaustedOpen(String stage) {
        return "open".equals(stage) ? new OpenResponseUnavailable()
                : new BusinessException(ErrorCode.AI_CALL_FAILED);
    }

    /**
     * 형식 검증을 거친 제안이며 승인안이나 공개 가능한 발언이 아니다.
     * 모델 원본 응답을 저장하거나 로그에 남기지 않는다.
     * 공개 전에 서버 후속 검증과 원자적인 세션 상태 전이가 필요하다.
     */
    public record WireResult(String requestId, String role, String stage,
                             Map<String,Object> response) {
        @Override public String toString() {
            return "WireResult[contract-checked, not approved]";
        }
    }

    /** 선택적 수정 비교의 호출 여부만 판단한다. 실제 호출 시 기존 승인 게이트를 다시 확인한다. */
    boolean comparisonEnabled() {
        return registry.activationAllowed() && client.enabled();
    }

    /** 의견의 선택적 호출만 판단. 실제 호출은 기존 승인 게이트를 다시 검증한다. */
    boolean opinionEnabled() {
        return registry.activationAllowed() && client.enabled();
    }

    WireResult invoke(V5RequestAssembler.Request request) {
        return invoke(request,()->{});
    }

    WireResult invoke(V5RequestAssembler.Request request, Runnable checkLease) {
        return invoke(0, request.key(),request.runId(),request.dataVersion(),request.payload(),
                request.evidenceIds(),request.planCorrection(),request.planCorrectionReason(),checkLease);
    }

    void admitRequest(long owner) {
        client.admitRequest(owner);
    }

    WireResult invoke(long owner, V5RequestAssembler.Request request, Runnable checkLease) {
        if (owner <= 0) throw new BusinessException(ErrorCode.AI_ACCESS_DENIED);
        return invoke(owner, request.key(),request.runId(),request.dataVersion(),request.payload(),
                request.evidenceIds(),request.planCorrection(),request.planCorrectionReason(),checkLease);
    }

    public WireResult invoke(String key, String runId, long dataVersion,
                             Map<String,Object> serverPayload, Set<String> serverEvidenceIds) {
        return invoke(0,key,runId,dataVersion,serverPayload,serverEvidenceIds,false,null,()->{});
    }

    private WireResult invoke(long owner, String key, String runId, long dataVersion,
                              Map<String,Object> serverPayload, Set<String> serverEvidenceIds, boolean planCorrection,
                              V5WireGuard.PlanRejected.Reason planCorrectionReason,Runnable checkLease) {
        if (planCorrection && !Set.of("pudding.prepare","wibee.prepare","dooji.prepare").contains(key))
            throw new IllegalStateException("PREPARE 교정 범위 오류");
        registry.requireActivationAllowed();
        var entry = registry.loadForInspection(key);
        String[] parts = key.split("\\.");
        String role = parts[0], stage = parts[1];
        String requestId = UUID.randomUUID().toString();
        Set<String> evidence = Set.copyOf(serverEvidenceIds);
        // 재시도와 모델 응답이 서버 투영을 변경하지 못하도록 복사한다.
        var payload = schema.readObject(schema.writeJson(serverPayload));
        var request = new LinkedHashMap<String,Object>();
        request.put("run_id", runId);
        request.put("data_version", dataVersion);
        request.put("request_id", requestId);
        request.put("role", role);
        request.put("stage", stage);
        request.put("payload", payload);
        try {
            guard.validateRequestAgainstSession(key, request, runId, dataVersion, payload);
            if ("analyze".equals(stage) && payload.get("server_fact_pack") != null) {
                // 서버 투영 자체가 잘못된 경우 모델 요청/교정으로 숨기지 않는다.
                var serverFacts = object(payload.get("server_fact_pack"));
                guard.validateFactPack(Map.of("type","FACT_PACK","payload",serverFacts),serverFacts,evidence);
            }
        } catch (BusinessException e) {
            if (e.getErrorCode() != ErrorCode.INVALID_INPUT) throw e;
            throw new IllegalStateException("서버 AI 요청 계약 검증 실패");
        }
        if (MEETING.contains(stage)) {
            var publicIds = ids((List<?>) payload.get("public_evidence"), "evidence_id");
            if (!evidence.containsAll(publicIds)) {
                throw new IllegalStateException("공개 근거가 서버 범위를 벗어났습니다.");
            }
            evidence = publicIds;
        }
        Object expectedSpeechId = payload.get("referenced_speech") instanceof Map<?,?> speech
                ? speech.get("speech_id") : null;
        String userJson = schema.writeJson(request);
        String systemPrompt = planCorrection ? entry.prompt()+PLAN_CORRECTION+planCorrectionHint(planCorrectionReason) : entry.prompt();
        var corrections=new LinkedHashSet<String>();
        boolean reviewedText=AnalysisPublicTextReview.requiresReview(stage,payload);
        // 금융 분석/배분 단계는 기존 2회. 공개 자연어만 최초 포함 최대 3회로 제한 교정한다.
        // 같은 단계의 공급자 재전송은 생성/검토 각각 최대 1회, 검토는 검증된 생성문 그대로 다시 확인한다.
        int maxAttempts=reviewedText?3:"prepare".equals(stage)?3:2;
        boolean generationTransportRetried=false;
        boolean reviewTransportRetried=false;
        var timing=new StageTiming();
        try {
            for (int attempt = 0; attempt < maxAttempts; attempt++) {
                LlmResult result=null;
                BusinessException providerFailure=null;
                timing.acquire(this::acquireProviderSlot);
                try {
                    // 큐/재시도 대기 중 만료되거나 승인 취소된 요청을 공급자로 보내지 않는다.
                    // 검사 실패는 공급자 오류로 분류하지 않는다.
                    timing.check(checkLease);
                    registry.requireActivationAllowed();
                    String prompt = systemPrompt+String.join("",corrections);
                    try {
                        timing.generationAttempts++;
                        result = owner == 0 ? client.generate(prompt, userJson) : client.generateForCustomer(owner, prompt, userJson);
                    } catch (BusinessException e) {
                        providerFailure=e;
                    }
                } finally {
                    providerSlots.release();
                }
                if (providerFailure!=null) {
                    var code=providerFailure.getErrorCode();
                    if (code == ErrorCode.INVALID_INPUT) {
                        throw new IllegalStateException("AI 호출 입력 검증 실패");
                    }
                    if ("open".equals(stage) && code == ErrorCode.AI_BUDGET_EXHAUSTED)
                        throw new OpenResponseUnavailable();
                    if (code != ErrorCode.AI_CALL_FAILED && code != ErrorCode.AI_EMPTY_RESPONSE) throw providerFailure;
                    if (providerFailure instanceof LlmProviderException failure) {
                        log.warn("AI_PROVIDER_ATTEMPT_FAILED role={} stage={} code={} attempt={} httpStatus={} retryable={}",
                                role,stage,code,attempt+1,failure.httpStatus(),failure.retryable());
                        if (!failure.retryable()) throw new BusinessException(ErrorCode.AI_CALL_FAILED);
                        // 안전한 내부 분류만 보존: 같은 세션의 명시적 재시도와 일반 의미 실패를 구분한다.
                        if (attempt+1>=maxAttempts || generationTransportRetried) {
                            if("open".equals(stage)) throw new OpenResponseUnavailable();
                            throw failure;
                        }
                        generationTransportRetried=true;
                        // 슬롯을 놓은 뒤 기다린다. 다른 역할은 진행하고 동시 재시도 집중을 완화한다.
                        pauseTransientRetry();
                    } else {
                        log.warn("AI_PROVIDER_ATTEMPT_FAILED role={} stage={} code={} attempt={}",role,stage,code,attempt+1);
                        // 빈 응답은 형식 교정. 미분류 공급자 실패 재전송은 기존 1회 한도 유지.
                        if (attempt+1>=maxAttempts || (code!=ErrorCode.AI_EMPTY_RESPONSE && generationTransportRetried)) {
                            if ("open".equals(stage) && code == ErrorCode.AI_EMPTY_RESPONSE)
                                throw new OpenResponseUnavailable();
                            throw new BusinessException(ErrorCode.AI_CALL_FAILED);
                        }
                        if(code!=ErrorCode.AI_EMPTY_RESPONSE) generationTransportRetried=true;
                    }
                    if(code==ErrorCode.AI_EMPTY_RESPONSE) corrections.add(responseCorrectionHint(Rejection.EMPTY_OUTPUT,stage));
                    continue;
                }
                Rejection rejection = Rejection.INCOMPLETE_FINISH;
                // 명시적 비정상 종료는 JSON 파싱보다 먼저 차단한다. UNKNOWN은 이전/미제공 공급자 호환.
                var finish = result == null ? LlmResult.FinishReason.UNKNOWN : result.finishReason();
                try {
                    if (finish != LlmResult.FinishReason.STOP && finish != LlmResult.FinishReason.UNKNOWN)
                        throw new BusinessException(ErrorCode.INVALID_INPUT,"AI 응답 종료 상태 오류");
                    rejection = Rejection.EMPTY_OUTPUT;
                    if (result == null || result.content() == null || result.content().isBlank())
                        throw new BusinessException(ErrorCode.INVALID_INPUT,"AI 응답 없음");
                    rejection = Rejection.JSON_PARSE;
                    var response = schema.readObject(result.content());
                    rejection = Rejection.RESPONSE_CONTRACT;
                    // ANALYZE/PREPARE의 CALC는 재개 경계에서 형식·연산·대상·근거를 함께 검증한다.
                    // 잘못된 CALC도 안전한 REJECTED로 교정할 수 있도록 여기서 먼저 소모하지 않는다.
                    boolean calculation = "CALC".equals(response.get("type")) && Set.of("analyze","prepare").contains(stage);
                    if (!calculation) guard.validateResponse(stage, response, expectedSpeechId, evidence);
                    if ("open".equals(stage)) {
                        rejection=Rejection.CANDIDATE_EXPLANATION;
                        AnalysisCandidateExplanation.validateForRequest(payload,response);
                    }
                    if (MEETING.contains(stage)) {
                        rejection=Rejection.MEETING_SPEECH;
                        AnalysisMeetingSpeech.validateForRequest(stage,payload,response);
                    }
                    if ("FACT_PACK_ACK".equals(response.get("type"))) {
                        rejection = Rejection.ACK_BINDING;
                        if (!"common.analyze".equals(key))
                            throw new BusinessException(ErrorCode.INVALID_INPUT,"공통 완료 확인 단계 오류");
                        var facts = guard.validateFactPackAck(response,requestId,object(payload.get("server_fact_pack")),evidence);
                        // 내부 워크플로는 기존 FACT_PACK 형태만 받는다. ACK/모델 원문을 저장하지 않는다.
                        response = new LinkedHashMap<>(Map.of("type","FACT_PACK","payload",facts));
                        log.info("AI_FACT_PACK_ACK_ACCEPTED role={} stage={}",role,stage);
                    } else if ("FACT_PACK".equals(response.get("type"))) {
                        rejection = Rejection.FACT_PACK_MISMATCH;
                        // 이전 공급자의 전체 응답은 기존 비교 검증을 그대로 적용한다.
                        var facts = guard.validateFactPack(response, object(payload.get("server_fact_pack")), evidence);
                        response = new LinkedHashMap<>(Map.of("type", "FACT_PACK", "payload", facts));
                        log.info("AI_FACT_PACK_LEGACY_ACCEPTED role={} stage={}",role,stage);
                    } else if ("compare".equals(stage)) {
                        guard.validateCompare(response, evidence, ids((List<?>) payload.get("changes"), "item_ref"),
                                ids((List<?>) object(payload.get("validation")).get("blockers"), "issue_ref"));
                    }
                    if (reviewedText) {
                        rejection=Rejection.PUBLIC_TEXT_REVIEW;
                        var reviewInput=AnalysisPublicTextReview.reviewInput(stage,payload,response);
                        long reviewStarted=System.nanoTime();
                        AnalysisPublicTextReview.Verdict verdict;
                        while(true) {
                            try {
                                // 의미 검토도 같은 공급자 동시 호출 상한과 대기 후 작업권 검사를 사용한다.
                                timing.acquire(this::acquireProviderSlot);
                                try {
                                    verdict=AnalysisPublicTextReview.verify(schema,(system,user)->{
                                        timing.reviewAttempts++;
                                        // 공개 문구 의미 검토도 같은 고객의 발표 호출 예산으로 집계한다.
                                        return owner == 0 ? client.generate(system,user) : client.generateForCustomer(owner,system,user);
                                    },reviewInput,()->{
                                        timing.check(checkLease);
                                        registry.requireActivationAllowed();
                                    });
                                } finally {
                                    providerSlots.release();
                                }
                                break;
                            } catch(BusinessException failure) {
                                log.warn("AI_PUBLIC_REVIEW_RESULT role={} stage={} generationAttempt={} decision=ERROR code={} elapsedMillis={}",
                                        role,stage,attempt+1,failure.getErrorCode(),java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-reviewStarted));
                                // 응답 의미/형식 거절이나 영구 장애는 재검토로 우회하지 않는다. 동일 생성문, 새 검토 ID.
                                if(failure instanceof LlmProviderException transientFailure) {
                                    if(!transientFailure.retryable()) throw failure;
                                    if(reviewTransportRetried) {
                                        if("open".equals(stage)) throw new OpenResponseUnavailable();
                                        throw failure;
                                    }
                                    reviewTransportRetried=true;
                                    log.warn("AI_PUBLIC_REVIEW_RETRY role={} stage={} generationAttempt={} httpStatus={}",
                                            role,stage,attempt+1,transientFailure.httpStatus());
                                    pauseTransientRetry();
                                    continue;
                                }
                                if ("open".equals(stage) && !Thread.currentThread().isInterrupted()
                                        && Set.of(ErrorCode.AI_CALL_FAILED,ErrorCode.AI_EMPTY_RESPONSE,
                                                ErrorCode.AI_BUDGET_EXHAUSTED).contains(failure.getErrorCode()))
                                    throw new OpenResponseUnavailable();
                                throw failure;
                            }
                        }
                        log.info("AI_PUBLIC_REVIEW_RESULT role={} stage={} generationAttempt={} decision={} reason={} elapsedMillis={}",
                                role,stage,attempt+1,verdict.allowed()?"ALLOW":"REJECT",verdict.reason(),
                                java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-reviewStarted));
                        if(!verdict.allowed()) throw new AnalysisPublicTextReview.Rejected(verdict.reason());
                    }
                    timing.accepted=true;
                    return new WireResult(requestId, role, stage, response);
                } catch (BusinessException e) {
                    if (e.getErrorCode() != ErrorCode.INVALID_INPUT) throw e;
                    if (e instanceof V5JsonSchemaValidator.ContractViolation) rejection = Rejection.RESPONSE_SCHEMA;
                    // 오류 메시지·JSON 경로·모델 원문·요청 ID·금융 값은 기록하지 않는다.
                    log.warn("AI_RESPONSE_REJECTED role={} stage={} reason={} finishReason={} attempt={} outputState={} outputTokens={}",
                            role,stage,rejection,finish,attempt+1,
                            result == null ? LlmResult.OutputState.EMPTY : result.outputState(),
                            result == null ? null : result.completionTokens());
                    // 안전 필터/거부의 우회 재요청은 하지 않는다. 단계별 고정 상한 이내에서 종료.
                    if (finish == LlmResult.FinishReason.FILTERED || finish == LlmResult.FinishReason.REFUSED) {
                        // OPEN은 이미 검산된 후보의 문구만 서버 근거에서 대체한다. 안전 필터 자체를 재요청하지 않는다.
                        if ("open".equals(stage)) throw new OpenResponseUnavailable();
                        throw new BusinessException(ErrorCode.AI_CALL_FAILED, "AI 응답을 검증할 수 없습니다.");
                    }
                    corrections.add(responseCorrectionHint(rejection,stage));
                    if(e instanceof AnalysisCandidateExplanation.Rejected rejected) {
                        log.warn("AI_CANDIDATE_EXPLANATION_REJECTED role={} stage={} reason={} attempt={}",role,stage,rejected.reason(),attempt+1);
                        corrections.add("\n[SERVER EXPLANATION CORRECTION] "+rejected.reason().correction());
                    }
                    if(e instanceof AnalysisMeetingSpeech.Rejected rejected) {
                        log.warn("AI_MEETING_SPEECH_REJECTED role={} stage={} reason={} attempt={}",role,stage,rejected.reason(),attempt+1);
                        corrections.add("\n[SERVER SPEECH CORRECTION] "+rejected.reason().correction());
                    }
                    if(e instanceof AnalysisPublicTextReview.Rejected rejected)
                        corrections.add("\n[SERVER REVIEW CORRECTION] "+rejected.reason().correction());
                    if (attempt+1>=maxAttempts) {
                        // 거절된 JSON, 고객 답변, 공급자 오류 상세는 응답에 포함하지 않는다.
                        throw exhaustedOpen(stage);
                    }
                }
            }
            throw new BusinessException(ErrorCode.AI_CALL_FAILED);
        } finally {
            timing.log(role,stage);
        }
    }

    /** 단일 Gateway 단계의 단조 시계 측정. 금융값/원문/ID를 기록하지 않는다. */
    private static final class StageTiming {
        private final long started=System.nanoTime();
        private long lastCheck=started;
        private long maxQueueNanos;
        private long maxCheckGapNanos;
        private int generationAttempts,reviewAttempts;
        private boolean accepted;
        void acquire(Runnable acquireSlot) {
            long begin=System.nanoTime();
            try { acquireSlot.run(); }
            finally { maxQueueNanos=Math.max(maxQueueNanos,System.nanoTime()-begin); }
        }
        void check(Runnable checkLease) {
            try { checkLease.run(); }
            finally {
                long now=System.nanoTime();
                maxCheckGapNanos=Math.max(maxCheckGapNanos,now-lastCheck);
                lastCheck=now;
            }
        }
        void log(String role,String stage) {
            long now=System.nanoTime();
            // 시작·종료 경계를 포함하는 콜백 간격이며 실제 DB 만료까지의 잔여 시간을 뜻하지 않는다.
            maxCheckGapNanos=Math.max(maxCheckGapNanos,now-lastCheck);
            log.info("AI_STAGE_TIMING role={} stage={} outcome={} generationAttempts={} reviewAttempts={} elapsedMillis={} maxQueueMillis={} maxCheckGapMillis={}",
                    role,stage,accepted?"WIRE_ACCEPTED":"NOT_ACCEPTED",generationAttempts,reviewAttempts,
                    TimeUnit.NANOSECONDS.toMillis(now-started),TimeUnit.NANOSECONDS.toMillis(maxQueueNanos),
                    TimeUnit.NANOSECONDS.toMillis(maxCheckGapNanos));
        }
    }

    private void acquireProviderSlot() {
        try {
            if (!providerSlots.tryAcquire(QUEUE_WAIT_SECONDS,TimeUnit.SECONDS)) {
                log.warn("AI_PROVIDER_QUEUE_TIMEOUT");
                throw new BusinessException(ErrorCode.AI_CALL_FAILED);
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.AI_CALL_FAILED);
        }
    }

    private static void pauseTransientRetry() {
        try {
            Thread.sleep(2_000L+ThreadLocalRandom.current().nextLong(0L,501L));
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.AI_CALL_FAILED);
        }
    }

    private static Set<String> ids(List<?> rows, String key) {
        Set<String> result = new HashSet<>();
        for (Object row : rows) result.add((String) object(row).get(key));
        return Set.copyOf(result);
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> object(Object value) {
        return (Map<String,Object>) value;
    }
}
