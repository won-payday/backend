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

/** 검산 공개 카드에서 역할별 논점을 만들고, 선택적 모델 또는 서버 결정으로 검증 발언을 확정한다. */
final class AnalysisOpinionProjection {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private AnalysisOpinionProjection() {}
    // 내부 기록 전용. 모델 비활성/실패를 실제 모델 성공으로 기록하지 않는다.
    enum Source { MODEL_SELECTED, SERVER_MODEL_OFF, SERVER_MODEL_ERROR }
    record Proposed(Map<String,Object> speech,String topicId,String summary,Source source) {}
    record Topic(String id,String summary,String challenge,String reply) {}
    private record Angle(String concern,String answer) {}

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
        var target = result.candidates().stream().filter(c -> entry.candidateId().equals(c.get("candidateId")))
                .findFirst().orElseThrow();
        String targetRole = (String)target.get("role"), opponent = entry.opponentRole();
        if (targetRole.equals(opponent)) throw new IllegalStateException("자기 상대 의견 오류");
        boolean reply = entry.challenge()!=null;
        var topics = topics(target,targetRole,opponent);
        if (reply) {
            // 구버전·다른 논점 또는 변조된 저장 반박을 새 문장에 임의 연결하지 않는다.
            topics = topics.stream().filter(t -> t.id().equals(entry.topicId())
                    && Objects.equals(t.challenge(),entry.challenge().get("message"))).toList();
        }
        if (topics.isEmpty()) throw new IllegalStateException("의견 논점 누락 또는 불일치");
        // 반박 근거 ID의 의미를 재반박에서도 바꾸지 않는다. 두 단계의 검증 문장은 별도 ID다.
        List<Map<String,Object>> evidence = new ArrayList<>();
        for (var topic : topics) {
            evidence.add(row("evidence_id",topic.id()+"-challenge","summary",topic.challenge()));
            if (reply) evidence.add(row("evidence_id",topic.id()+"-reply","summary",topic.reply()));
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
                var selected = topics.stream().filter(t -> List.of(t.id()+"-"+stage).equals(response.response().get("evidence_ids"))
                        && Objects.equals(reply?t.reply():t.challenge(),response.response().get("text"))).findFirst()
                        .orElseThrow(() -> new BusinessException(ErrorCode.AI_CALL_FAILED,"공개 의견의 근거와 문장을 검증할 수 없습니다."));
                Map<String,Object> frozen;
                try { frozen = meeting.freeze(request,response,true); }
                catch (BusinessException invalidResponse) {
                    if (invalidResponse.getErrorCode()!=ErrorCode.INVALID_INPUT) throw invalidResponse;
                    throw new BusinessException(ErrorCode.AI_CALL_FAILED);
                }
                return new Proposed(frozen,selected.id(),selected.summary(),Source.MODEL_SELECTED);
            } catch (BusinessException unavailable) {
                // 공급자/모델 응답 실패만 대체한다. 내부 요청 오류, 검산 오류, 작업권 상실은 숨기지 않는다.
                if (!Set.of(ErrorCode.AI_DISABLED,ErrorCode.AI_CALL_FAILED,ErrorCode.AI_EMPTY_RESPONSE)
                        .contains(unavailable.getErrorCode())) throw unavailable;
                source = Source.SERVER_MODEL_ERROR;
            }
        }
        var selected = topics.getFirst();
        var response = row("text",reply?selected.reply():selected.challenge(),
                "responds_to",reference.get("speech_id"),"evidence_ids",List.of(selected.id()+"-"+stage));
        var frozen = meeting.freezeServerOpinion(request,response);
        return new Proposed(frozen,selected.id(),selected.summary(),source);
    }

    // 공통 필수액은 논점으로 삼지 않는다. 조건부 생활비만 별도로 비교한다.
    static List<Topic> topics(Map<String,Object> card,String owner,String opponent) {
        var lines = rows(card.get("lines")).stream().filter(AnalysisOpinionProjection::optionalLine)
                .sorted(Comparator.comparingInt((Map<String,Object> l) -> rank(opponent,(String)l.get("category")))
                        .thenComparing(Comparator.comparingLong((Map<String,Object> l) -> amount(l.get("amountKrw"))).reversed())
                        .thenComparing(l -> Objects.toString(l.get("category"),""))
                        .thenComparing(l -> Objects.toString(l.get("lineId"),""))).toList();
        var topics = new ArrayList<Topic>();
        for (var line : lines) {
            String category = (String)line.get("category");
            String focus = label(line)+" "+money(amount(line.get("amountKrw")));
            var angle = angle(opponent,category);
            topics.add(topic("opinion-v2-topic-"+(topics.size()+1),focus,owner,opponent,angle));
        }
        if (topics.isEmpty()) {
            // 차이가 없는 검산안에 반박을 꾸며내지 않는다. 선택 배정 없음이라는 공개 사실만 설명한다.
            String focus = "배정 합계 "+money(amount(card.get("totalNewAllocationKrw")))+"(별도 선택 배정 없음)";
            var neutral = switch(opponent) {
                case "PUDDING" -> new Angle("추가 여유금 선택은 없네. 실제 지출 변동을 확인해야 해.",
                        "별도 여유금 배정 없이 필수·예정 몫을 보존한 안이야. 지출 변동은 실제 상황에 따라 확인해야 해.");
                case "WIBEE" -> new Angle("별도 추가 상환 선택은 없네. 약정이 있다면 일정과 조건이 중요해.",
                        "별도 추가 상환을 늘리지 않는 안이야. 약정이 있는 항목은 기존 일정과 조건대로 따로 확인해야 해.");
                case "DOOJI" -> new Angle("새로 모으는 선택 배정은 없네. 억지로 늘릴 수는 없지.",
                        "추가 저축·투자 배정을 넣지 않은 안이야. 예정 납입과 별개로 새로운 몫은 만들지 않아.");
                default -> throw new IllegalStateException("의견 화자 오류");
            };
            topics.add(topic("opinion-v2-no-choice",focus,owner,opponent,neutral));
        }
        return List.copyOf(topics);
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

    // 반박자 관점 × 실제 선택 항목으로 한 쟁점과 그에 직접 대응하는 답변을 함께 정의한다.
    // 답변은 계획의 선택·대가를 설명할 뿐 실행·수익·잔액을 보장하지 않는다.
    private static Angle angle(String opponent,String category) {
        return switch(opponent) {
            case "PUDDING" -> switch(category) {
                case "EXTRA_CASH" -> new Angle("여유금을 남겨도 이번 주기 지출 변동을 감당할지는 따져야 해.",
                        "생활비와 별도로 남긴 몫이야. 다른 배정을 줄이는 대신 유동성을 남긴 선택이지. 실제 지출은 달라질 수 있어.");
                case "EXTRA_DEBT" -> new Angle("추가로 갚으면 이 원금에서 남길 생활비 여유가 줄 수 있잖아.",
                        "추가 상환에 몫을 둔 만큼 여유금으로 돌릴 몫은 줄어. 상환 조건과 비용은 실행 전에 다시 확인해야 해.");
                case "SAVING" -> new Angle("납입할 몫만큼 당장 쓸 수 있는 여유를 잃을 수 있잖아.",
                        "납입에 배정한 몫은 이번 원금의 현금 여유와 맞바꾼 선택이야. 납입 조건과 생활비 여유를 함께 확인해야 해.");
                case "INVESTMENT" -> new Angle("이 돈을 증권계좌에 넣으면 생활비로 남길 몫이 줄잖아.",
                        "이 원금에서 현금으로 남길 몫 대신 증권계좌 입금에 배정한 거야. 실제 매수·수익은 확정된 게 아니야.");
                case "LIVING" -> new Angle("소비를 줄인다는 전제가 지켜지지 않으면 생활비가 모자랄 수 있잖아.",
                        "생활비 절감이 지켜져야 성립하는 안이야. 지출이 달라지면 그대로 실행하지 말고 재검산해야 해.");
                default -> throw new IllegalStateException("선택 의견 항목 오류");
            };
            case "WIBEE" -> switch(category) {
                case "EXTRA_CASH" -> new Angle("그만큼 추가 상환 등에 쓰지 않는 선택이야. 비용과 조건은 비교했어?",
                        "현금으로 남기는 선택이라 이 몫을 추가 상환에 쓰지 않아. 상환 가능 여부와 비용은 별도 확인해야 해.");
                case "EXTRA_DEBT" -> new Angle("추가 상환일과 수수료 조건까지 따져야지. 절감액을 단정하면 안 돼.",
                        "상환에 배정한 금액일 뿐 절감액 보장은 아니야. 예정일의 잔액·수수료 등 조건을 다시 확인해야 해.");
                case "SAVING" -> new Angle("납입 예정일과 한도·약정 조건까지 맞는지 따져야지.",
                        "납입에 몫을 둔 계획이야. 실제 실행 전에 납입 한도·예정일·약정 조건을 다시 확인해야 해.");
                case "INVESTMENT" -> new Angle("계좌 입금 예정일과 이체 조건을 따졌어? 매수 비용까지 확정된 건 아니잖아.",
                        "증권계좌 입금에 배정한 몫이야. 이체 조건은 실행 전에 확인하고 매수·비용은 확정하지 않아.");
                case "LIVING" -> new Angle("절감 전제가 깨지면 예정 지출을 감당할 수 있는지 다시 따져야지.",
                        "절감이 지켜져야 이 배정이 성립해. 전제가 달라지면 약정·예정 지출을 줄이지 말고 재검산해야 해.");
                default -> throw new IllegalStateException("선택 의견 항목 오류");
            };
            case "DOOJI" -> switch(category) {
                case "EXTRA_CASH" -> new Angle("그만큼 새로 모을 몫으로는 못 쓰잖아. 저축·투자 배정도 보자!",
                        "이 몫은 모으는 대신 현금으로 남긴 선택이야. 추가 저축·투자에 돌릴 몫을 줄이는 대가는 있어.");
                case "EXTRA_DEBT" -> new Angle("추가로 갚을 몫만큼 모으는 데 쓸 돈도 줄어. 그 선택의 대가는 봐야지!",
                        "추가 상환을 우선한 몫이라 모으는 데 쓸 몫은 줄어. 실제 상환 조건과 비용은 별도로 확인해야 해.");
                case "SAVING" -> new Angle("모을 몫은 좋지! 다만 이 납입에 쓰면 다른 저축·투자에 돌릴 몫은 줄어.",
                        "이 원금에서 적금 납입을 우선한 선택이야. 다른 투자 배정과 맞바꾸는 몫이고 수익을 보장하진 않아.");
                case "INVESTMENT" -> new Angle("모을 몫을 잡았네! 계좌에 넣는 것과 실제 자산을 사는 건 구분해야지.",
                        "증권계좌에 입금할 몫을 정한 안이야. 매수나 수익은 확정하지 않았고 다른 배정에 쓸 몫은 줄어.");
                case "LIVING" -> new Angle("줄인 생활비로 모을 몫을 늘릴 여지가 있지. 하지만 절감이 실제로 돼야 해.",
                        "절감 전제가 있어야 가능한 배정이야. 지출이 달라지면 새로 모을 몫도 다시 계산해야 해.");
                default -> throw new IllegalStateException("선택 의견 항목 오류");
            };
            default -> throw new IllegalStateException("의견 화자 오류");
        };
    }

    private static Topic topic(String id,String focus,String owner,String opponent,Angle angle) {
        String challenge = switch(opponent) {
            case "PUDDING" -> address(owner)+", 음... "+focus+". "+angle.concern();
            case "WIBEE" -> address(owner)+", "+focus+". "+angle.concern();
            case "DOOJI" -> address(owner)+", "+focus+"! "+angle.concern();
            default -> throw new IllegalStateException("의견 화자 오류");
        };
        String reply = switch(owner) {
            case "PUDDING" -> "음... "+angle.answer();
            case "WIBEE" -> "내 안의 기준은 이거야. "+angle.answer();
            case "DOOJI" -> "내 선택은 분명해! "+angle.answer();
            default -> throw new IllegalStateException("의견 화자 오류");
        };
        if (challenge.isBlank() || reply.isBlank() || challenge.codePointCount(0,challenge.length())>120
                || reply.codePointCount(0,reply.length())>120)
            throw new IllegalStateException("검증 의견 길이 오류");
        return new Topic(id,focus,challenge,reply);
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
    private static String address(String role) {
        return switch(role) {
            case "PUDDING" -> "푸딩아";
            case "WIBEE" -> "위비야";
            case "DOOJI" -> "두지야";
            default -> throw new IllegalStateException("의견 역할 오류");
        };
    }
}
