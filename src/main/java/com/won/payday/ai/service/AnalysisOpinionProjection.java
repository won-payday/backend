package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.amount;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.BooleanSupplier;
import tools.jackson.databind.json.JsonMapper;

/** 검산 공개 근거로 모델의 반박·재반박을 검증하고, 승인된 비차단 서버 안내 경로를 구분한다. */
final class AnalysisOpinionProjection {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private AnalysisOpinionProjection() {}
    // 내부 기록 전용. 모델 비활성/실패를 실제 모델 성공으로 기록하지 않는다.
    enum Source { MODEL_SELECTED, MODEL_AUTHORED, SERVER_MODEL_OFF, SERVER_MODEL_ERROR }
    record Proposed(Map<String,Object> speech,String topicId,String summary,Source source) {}
    record Topic(String id,String summary) {}

    static Proposed generate(V5RequestAssembler assembler,V5MeetingProjection meeting,
            AnalysisRunStore.OpinionWork work,BooleanSupplier modelEnabled,
            Function<V5RequestAssembler.Request,V5ModelGateway.WireResult> invoke) {
        var result = work.result();
        var entry = work.entry();
        var lease = work.lease();
        var scope = new V5RequestAssembler.Scope(lease.owner(),lease.id(),lease.factPackVersion(),result.dataAsOf());
        if (work.meeting()==null || work.meeting().version()!=result.version()
                || !Objects.equals(work.meeting().syncId(),result.syncId())
                || !work.meeting().asOf().isEqual(result.dataAsOf())
                || !AnalysisWorkflow.openingsComplete(result.candidates(),result.speeches()))
            throw new IllegalStateException("의견 후보 검증 자료 누락");
        meeting.validateCandidates(scope,work.meeting().validated());
        LocalDate day = result.dataAsOf().atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate();
        var rebuilt = work.meeting().validated().stream().map(c -> AnalysisCandidateVerifier.publicCard(c,day)).toList();
        // 저장된 공개 카드는 같은 검산 객체에서 다시 투영한 카드와 일치해야 한다.
        if (!JSON.readTree(JSON.writeValueAsString(rebuilt)).equals(JSON.readTree(JSON.writeValueAsString(result.candidates()))))
            throw new IllegalStateException("공개 카드 검산 결과 불일치");
        for(var opening:result.speeches()) {
            var own=rebuilt.stream().filter(c->Objects.equals(c.get("candidateId"),opening.get("candidateId")))
                    .findFirst().orElseThrow();
            if(!AnalysisMeetingSpeech.validOpening(AnalysisCandidateExplanation.catalog(own),opening.get("message")))
                throw new IllegalStateException("공개 첫 발표 검산 결과 불일치");
        }
        var target = result.candidates().stream().filter(c -> entry.candidateId().equals(c.get("candidateId")))
                .findFirst().orElseThrow();
        String targetRole = (String)target.get("role"), opponent = entry.opponentRole();
        if (targetRole.equals(opponent)) throw new IllegalStateException("자기 상대 의견 오류");
        boolean reply = entry.challenge()!=null;
        var topics = topics(target,targetRole,opponent);
        if (reply) {
            // 구버전·다른 논점 또는 변조된 저장 반박을 새 문장에 임의 연결하지 않는다.
            topics = topics.stream().filter(t -> t.id().equals(entry.topicId()) && validStoredChallenge(t,entry)).toList();
        }
        if (topics.isEmpty()) throw new IllegalStateException("의견 논점 누락 또는 불일치");
        // 동일 논점의 사실 명사구를 두 단계에서 동일하게 유지한다. 완성 발언을 모델에 제공하지 않는다.
        List<Map<String,Object>> evidence = new ArrayList<>();
        for (var topic : topics) {
            evidence.add(row("evidence_id",topic.id()+"-challenge","summary",topic.summary()));
            if (reply) evidence.add(row("evidence_id",topic.id()+"-reply","summary",topic.summary()));
        }
        var ids = evidence.stream().map(e -> (String)e.get("evidence_id")).toList();
        var cards = result.candidates().stream().map(card -> row("plan_ref",card.get("candidateId"),"version",result.version(),
                "role",wire((String)card.get("role")),"total_new_allocation_krw",card.get("totalNewAllocationKrw"),
                "items",rows(card.get("lines")).stream().map(line -> row("label",label(line),"amount_krw",line.get("amountKrw"),
                        "execution_day",line.get("executionDate")==null?null:
                                ChronoUnit.DAYS.between(day,LocalDate.parse((String)line.get("executionDate"))))).toList(),
                "advantages",List.of(),"downsides",List.of(),"conditions",List.of(),
                "public_evidence_ids",entry.candidateId().equals(card.get("candidateId"))?ids:List.of())).toList();
        List<Map<String,Object>> history = new ArrayList<>();
        for (var opening : result.speeches()) history.add(row("speech_id",opening.get("messageId"),
                "turn_no",opening.get("seq"),"speaker",wire((String)opening.get("role")),"stage","open",
                "text",opening.get("message"),"responds_to",null,"evidence_ids",List.of()));
        Map<String,Object> reference;
        if (reply) {
            var challenge = entry.challenge();
            reference = row("speech_id",challenge.get("messageId"),"turn_no",4,"speaker",wire(opponent),
                    "stage","challenge","text",challenge.get("message"),
                    "responds_to",((List<?>)challenge.get("replyToMessageIds")).getFirst(),"evidence_ids",List.of(entry.topicId()+"-challenge"));
            history.add(reference);
        } else reference = history.stream().filter(h -> wire(targetRole).equals(h.get("speaker"))).findFirst().orElseThrow();
        // 현재 쌍에 필요한 3개 발표와 해당 반박만 모델에 전달한다. 전역 REST seq는 저장 시 부여한다.
        String speaker = wire(reply?targetRole:opponent), addressed = wire(reply?opponent:targetRole);
        String stage = reply?"reply":"challenge";
        var request = assembler.checked(speaker+"."+stage,scope,row("speaker",speaker,"addressed_to",addressed,
                "turn_no",history.size()+1,"referenced_speech",reference,"public_cards",cards,
                "public_evidence",evidence,"public_history",history),Set.copyOf(ids));
        // 서버 검산·공개 투영·요청 계약은 모델 활성 여부와 무관하게 먼저 검증한다.
        Source source = Source.SERVER_MODEL_OFF;
        if (modelEnabled.getAsBoolean()) {
            try {
                var response = invoke.apply(request);
                if (response == null || response.response() == null
                        || !request.key().equals(response.role()+"."+response.stage()))
                    throw new BusinessException(ErrorCode.AI_CALL_FAILED);
                var selected = topics.stream().filter(t -> List.of(t.id()+"-"+stage).equals(response.response().get("evidence_ids"))).findFirst()
                        .orElseThrow(() -> new BusinessException(ErrorCode.AI_CALL_FAILED,"공개 의견의 근거를 검증할 수 없습니다."));
                Map<String,Object> frozen;
                try {
                    AnalysisMeetingSpeech.validateForRequest(stage,request.payload(),response.response());
                    frozen = meeting.freeze(request,response,true);
                }
                catch (BusinessException invalidResponse) {
                    if (invalidResponse.getErrorCode()!=ErrorCode.INVALID_INPUT) throw invalidResponse;
                    throw new BusinessException(ErrorCode.AI_CALL_FAILED);
                }
                return new Proposed(frozen,selected.id(),selected.summary(),Source.MODEL_AUTHORED);
            } catch (BusinessException unavailable) {
                // 일시 공급자 장애는 서버 발언으로 완료 처리하지 않는다. 해당 의견만 FAILED로 저장하고
                // 기존 새 키 재요청에서 검토된 반박을 보존하며 누락된 발언만 재호출한다.
                if(unavailable instanceof com.won.payday.ai.client.LlmProviderException provider && provider.retryable())
                    throw unavailable;
                // 나머지 예상된 모델 실패의 기존 명시적 서버 안내 및 내부 오류 구분은 유지한다.
                if (!Set.of(ErrorCode.AI_DISABLED,ErrorCode.AI_CALL_FAILED,ErrorCode.AI_EMPTY_RESPONSE)
                        .contains(unavailable.getErrorCode())) throw unavailable;
                source = Source.SERVER_MODEL_ERROR;
            }
        }
        var selected = topics.getFirst();
        var response = row("text",serverNotice(selected,reply),
                "responds_to",reference.get("speech_id"),"evidence_ids",List.of(selected.id()+"-"+stage));
        var frozen = meeting.freezeServerOpinion(request,response);
        return new Proposed(frozen,selected.id(),selected.summary(),source);
    }

    // 고객이 선택한 고정안의 선택 배정과 검산 효과만 논점으로 사용한다.
    static List<Topic> topics(Map<String,Object> card,String owner,String opponent) {
        if(owner.equals(opponent)) throw new IllegalStateException("자기 상대 의견 오류");
        var lines = rows(card.get("lines")).stream().filter(AnalysisOpinionProjection::optionalLine)
                .sorted(Comparator.comparingInt((Map<String,Object> l) -> rank(opponent,(String)l.get("category")))
                        .thenComparing(Comparator.comparingLong((Map<String,Object> l) -> amount(l.get("amountKrw"))).reversed())
                        .thenComparing(l -> Objects.toString(l.get("category"),""))
                        .thenComparing(l -> Objects.toString(l.get("lineId"),""))).toList();
        var topics = new ArrayList<Topic>();
        for(var line:lines) {
            String focus=label(line)+" "+money(amount(line.get("amountKrw")));
            String condition=switch((String)line.get("category")) {
                case "EXTRA_CASH" -> " 유지 계획(추가 상환·저축·투자에 미배정)";
                case "EXTRA_DEBT" -> " 배정(현금 여유·상환 조건 확인 필요)";
                case "SAVING" -> " 배정(현금 여유·납입 조건 확인 필요)";
                case "INVESTMENT" -> " 배정(현금 여유 확인·실제 매수 아님)";
                case "LIVING" -> " 배정(절감 미달 시 여유금 부족 가능)";
                default -> throw new IllegalStateException("선택 의견 항목 오류");
            };
            topics.add(new Topic(AnalysisMeetingSpeech.TOPIC_PREFIX+"topic-"+(topics.size()+1),focus+condition));
        }
        if(topics.isEmpty()) topics.add(new Topic(AnalysisMeetingSpeech.TOPIC_PREFIX+"no-choice",
                "배정 합계 "+money(amount(card.get("totalNewAllocationKrw")))+"(별도 선택 배정 없음)"));
        // #135의 동일 카탈로그를 사용한다. 날짜·금액·조건이 함께 검산된 금융 효과만 별도 논점으로 둔다.
        // 필수 배정액 자체를 장단점으로 꾸미지 않고, 다른 비교 기간/과세 기준을 합산하지 않는다.
        for(var fact:rows(AnalysisCandidateExplanation.catalog(card).get("facts"))) {
            if(!Set.of("advantages","drawbacks").contains(fact.get("kind"))) continue;
            for(String phrase:AnalysisCandidateVerifier.strings(fact.get("phrases"))) {
                if(!phrase.matches("^[0-9]{4}-[0-9]{2}-[0-9]{2}.*[0-9][0-9,]*원.*")
                        || phrase.codePointCount(0,phrase.length())>90
                        || topics.stream().anyMatch(t->t.summary().equals(phrase))) continue;
                topics.add(new Topic(AnalysisMeetingSpeech.TOPIC_PREFIX+"effect-"+fact.get("fact_id"),phrase));
                break;
            }
        }
        return List.copyOf(topics);
    }

    private static boolean validStoredChallenge(Topic topic,AnalysisOpinionState.Entry entry) {
        var source=entry.challengeSource();
        Object text=entry.challenge().get("message");
        if(source==Source.MODEL_AUTHORED) return AnalysisMeetingSpeech.matches("challenge",text,topic.summary());
        if(source==Source.SERVER_MODEL_OFF || source==Source.SERVER_MODEL_ERROR)
            return Objects.equals(serverNotice(topic,false),text);
        return false; // 예전 v2 논점과 모델 선택 문장을 새 계약에 임의 연결하지 않는다.
    }

    /** 승인된 OFF/예상 오류의 비차단 경로. 캐릭터가 실제 발언한 것으로 위장하지 않는다. */
    private static String serverNotice(Topic topic,boolean reply) {
        String text="[서버 안내·AI 의견 미생성] "+topic.summary()+(reply?" 관련 조건을 재확인하세요.":" 관련 조건을 확인하세요.");
        if(text.codePointCount(0,text.length())>120)
            text="[서버 안내·AI 의견 미생성] 해당 검산 근거와 조건을 확인하세요.";
        return text;
    }

    private static boolean optionalLine(Map<String,Object> line) {
        long value = amount(line.get("amountKrw"));
        String category = (String)line.get("category");
        if ("LIVING".equals(category)) return value>0 && "CONDITIONAL".equals(line.get("certainty"));
        if (value<=0) return false;
        return Set.of("EXTRA_CASH","EXTRA_DEBT").contains(category)
                || Set.of("SAVING","INVESTMENT").contains(category) && !"KEEP".equals(line.get("timing"));
    }

    /** OFF/실패의 서버 선택 순서: 역할의 관심사 → 큰 실제 배정액 → 고정 ID. */
    private static int rank(String opponent,String category) {
        return switch(opponent) {
            case "PUDDING" -> List.of("LIVING","INVESTMENT","SAVING","EXTRA_DEBT","EXTRA_CASH").indexOf(category);
            case "WIBEE" -> List.of("EXTRA_DEBT","INVESTMENT","SAVING","EXTRA_CASH","LIVING").indexOf(category);
            case "DOOJI" -> List.of("EXTRA_CASH","EXTRA_DEBT","LIVING","SAVING","INVESTMENT").indexOf(category);
            default -> throw new IllegalStateException("의견 화자 오류");
        };
    }

    private static String money(long value) { return String.format(Locale.KOREA,"%,d원",value); }

    private static String label(Map<String,Object> line) {
        boolean keep = "KEEP".equals(line.get("timing"));
        return switch((String)line.get("category")) {
            case "LIVING" -> "CONDITIONAL".equals(line.get("certainty"))?"절감 전제 생활비":"생활비";
            case "EXTRA_CASH" -> "추가 여유금";
            case "REQUIRED_DEBT" -> "약정 상환";
            case "EXTRA_DEBT" -> "추가 대출 상환";
            case "SAVING" -> keep?"적금 자동납입":"적금 납입";
            case "INVESTMENT" -> keep?"증권 정기이체":"증권계좌 입금";
            default -> throw new IllegalStateException("공개 의견 항목 오류");
        };
    }

    private static String wire(String role) { return role.toLowerCase(Locale.ROOT); }
}
