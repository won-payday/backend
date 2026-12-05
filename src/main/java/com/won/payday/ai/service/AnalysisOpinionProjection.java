package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.amount;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import tools.jackson.databind.json.JsonMapper;

/** 공개 카드에서 증명할 수 있는 논점만 제안하고, 모델이 선택한 검증 문장만 확정한다. */
final class AnalysisOpinionProjection {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private AnalysisOpinionProjection() {}
    record Proposed(Map<String,Object> speech,String topicId,String summary) {}
    private record Topic(String id,String summary,String challenge,String reply) {}

    static Proposed generate(V5RequestAssembler assembler,V5MeetingProjection meeting,
            AnalysisRunStore.OpinionWork work,Function<V5RequestAssembler.Request,V5ModelGateway.WireResult> invoke) {
        var result = work.result();
        var entry = work.entry();
        var lease = work.lease();
        var scope = new V5RequestAssembler.Scope(lease.owner(),lease.id(),lease.revision(),result.dataAsOf());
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
        if (reply) topics = topics.stream().filter(t -> t.id().equals(entry.topicId())).toList();
        if (topics.isEmpty()) throw new IllegalStateException("의견 논점 누락");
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
        var response = invoke.apply(request);
        var selected = topics.stream().filter(t -> List.of(t.id()+"-"+stage).equals(response.response().get("evidence_ids"))
                && Objects.equals(reply?t.reply():t.challenge(),response.response().get("text"))).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.AI_CALL_FAILED,"공개 의견의 근거와 문장을 검증할 수 없습니다."));
        var frozen = meeting.freeze(request,response,true);
        return new Proposed(frozen,selected.id(),selected.summary());
    }

    private static List<Topic> topics(Map<String,Object> card,String owner,String opponent) {
        var topics = new ArrayList<Topic>();
        for (var line : rows(card.get("lines"))) {
            if (amount(line.get("amountKrw"))<=0) continue;
            String label = label(line);
            String value = String.format(Locale.KOREA,"%,d원",amount(line.get("amountKrw")));
            String category = (String)line.get("category");
            String concern = switch(category) {
                case "LIVING" -> "이번 주기 지출을 감당할 몫인지 확인해야지.";
                case "EXTRA_CASH" -> "여유금을 남기는 대신 다른 선택에 쓸 몫도 살펴봐야지.";
                case "REQUIRED_DEBT" -> "약정 납부 일정과 금액을 확인해야지.";
                case "EXTRA_DEBT" -> "실행 전 상환 조건과 비용 확인도 필요해.";
                case "SAVING" -> "납입 조건과 예정일을 확인해야지.";
                case "INVESTMENT" -> "계좌 이체와 실제 매수는 구분해야지.";
                default -> throw new IllegalStateException("공개 의견 항목 오류");
            };
            // 다른 역할의 선택을 실제로 확인하는 한 가지 관점만 덧붙인다.
            if ("PUDDING".equals(opponent) && Set.of("EXTRA_DEBT","SAVING","INVESTMENT").contains(category))
                concern = "이번 주기 생활비 여유도 함께 확인해야지.";
            if ("WIBEE".equals(opponent) && "INVESTMENT".equals(category))
                concern = "입금 예정일과 실행 조건도 확인해야지.";
            if ("DOOJI".equals(opponent) && "EXTRA_CASH".equals(category))
                concern = "남기는 몫과 저축에 배정한 몫의 차이도 살펴보자.";
            String answer = switch(category) {
                case "LIVING" -> "이번 주기 지출용 배정이야. 실제 지출을 확인할게.";
                case "EXTRA_CASH" -> "생활비와 별도로 남기는 몫이야. 다른 배정과 함께 비교할게.";
                case "REQUIRED_DEBT" -> "약정 납부용 몫이야. 약정에 맞춰 확인할게.";
                case "EXTRA_DEBT" -> "추가 상환 계획이야. 실행 전 비용과 조건을 확인할게.";
                case "SAVING" -> "적금 납입용 몫이야. 예정 납입과 추가 납입은 구분할게.";
                case "INVESTMENT" -> "증권계좌 입금용 몫이야. 매수나 수익을 확정한 건 아니야.";
                default -> throw new IllegalStateException("공개 의견 항목 오류");
            };
            String focus = label+" "+value+" 배정";
            String challenge = switch(opponent) {
                case "PUDDING" -> address(owner)+", 음... "+focus+"이네. "+concern;
                case "WIBEE" -> address(owner)+", "+focus+"을 짚어볼게. "+concern;
                case "DOOJI" -> address(owner)+", "+focus+"! "+concern;
                default -> throw new IllegalStateException("의견 화자 오류");
            };
            String reply = switch(owner) {
                case "PUDDING" -> "음... 내 "+focus+"은 "+answer;
                case "WIBEE" -> "내 안의 "+focus+"은 "+answer;
                case "DOOJI" -> focus+"! "+answer;
                default -> throw new IllegalStateException("의견 화자 오류");
            };
            if (challenge.codePointCount(0,challenge.length())>120 || reply.codePointCount(0,reply.length())>120)
                throw new IllegalStateException("검증 의견 길이 오류");
            topics.add(new Topic("opinion-topic-"+(topics.size()+1),focus,challenge,reply));
        }
        return List.copyOf(topics);
    }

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
