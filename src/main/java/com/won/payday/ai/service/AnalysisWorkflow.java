package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.*;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5RequestAssembler.require;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.contract.V5WireGuard.PlanRejected;
import com.won.payday.ai.service.V5ModelGateway.WireResult;
import com.won.payday.ai.service.V5RequestAssembler.Request;
import com.won.payday.ai.service.V5RequestAssembler.Scope;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.Set;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
class AnalysisWorkflow {
    static final List<String> SEATS = List.of("pudding", "wibee", "dooji");
    static final int OPENING_COUNT = SEATS.size();
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final V5RequestAssembler assembler;
    private final V5WireGuard guard;
    private final V5MeetingProjection meeting;
    private final AnalysisCandidateVerifier verifier;

    @FunctionalInterface
    interface CalculationPort {
        V5Continuation.CalculationStep calculate(Request request, WireResult response, List<Map<String,Object>> previous,
                                                 Set<String> signatures, int remainingCorrections);
        // 기존 테스트용 CALC 포트는 효과를 임의 생성하지 않는다. 실제 원천 연결 포트만 구현한다.
        default void attachEffects(Map<String,Object> checked,List<Rule> rules) {}
    }
    // 역할/단계별 한 작업의 안전 상한. 질문 및 공급자 자체 재시도는 별도다.
    static final int MAX_CALC_STEPS = 8;
    static final int CALC_CORRECTIONS = 2;
    // PREPARE의 PLAN/QUESTION 의미 거절 합산: 최초 + 최대 2회 교정. CALC/게이트웨이 재시도와 별개.
    static final int MAX_PLAN_REJECTIONS = 3;

    record Prepared(Scope scope, Request analyze, long budget, List<Rule> rules, V5References.Saved aliases,
                    Map<String,Map<String,Object>> existingFunds, List<V5InputProjection.ScopedAnswer> answers,
                    Map<String,Long> optionalAccountCaps, CalculationPort calculationPort, DoojiReductionQuestion.Offer reduction) {
        Prepared {
            optionalAccountCaps = Map.copyOf(optionalAccountCaps);
        }
        Prepared(Scope scope, Request analyze, long budget, List<Rule> rules, V5References.Saved aliases,
                 Map<String,Map<String,Object>> existingFunds, List<V5InputProjection.ScopedAnswer> answers,
                 Map<String,Long> optionalAccountCaps, CalculationPort calculationPort) {
            this(scope, analyze, budget, rules, aliases, existingFunds, answers, optionalAccountCaps, calculationPort, null);
        }
        Prepared(Scope scope, Request analyze, long budget, List<Rule> rules, V5References.Saved aliases,
                 Map<String,Map<String,Object>> existingFunds, List<V5InputProjection.ScopedAnswer> answers,
                 Map<String,Long> optionalAccountCaps) {
            this(scope, analyze, budget, rules, aliases, existingFunds, answers, optionalAccountCaps, null);
        }
        Prepared(Scope scope, Request analyze, long budget, List<Rule> rules, V5References.Saved aliases,
                 Map<String,Map<String,Object>> existingFunds, List<V5InputProjection.ScopedAnswer> answers) {
            this(scope, analyze, budget, rules, aliases, existingFunds, answers, Map.of(), null);
        }
        @Override public String toString() { return "Prepared[redacted]"; }
    }
    record Published(String syncId, long version, OffsetDateTime dataAsOf, List<Map<String,Object>> candidates,
                     List<Map<String,Object>> speeches) {}
    record Draft(String syncId, long version, OffsetDateTime asOf, List<Map<String,Object>> validated,
                 List<Map<String,Object>> history, List<Map<String,Object>> speeches,
                 Map<String,AnalysisCalcCheckpoint> calculations, boolean commonAccepted,
                 Map<String,Integer> planRejections) {
        Draft {
            validated = List.copyOf(validated);
            history = List.copyOf(history);
            speeches = List.copyOf(speeches);
            calculations = calculations == null ? Map.of() : Map.copyOf(calculations);
            if (!Set.of("common.analyze","pudding.prepare","wibee.prepare","dooji.prepare")
                    .containsAll(calculations.keySet())) throw new IllegalStateException("계산 체크포인트 역할 오류");
            // 기존 JSONB 필드명 유지. 역할별 PLAN 및 모델 QUESTION 의미 거절을 합산한다.
            planRejections = planRejections == null ? Map.of() : Map.copyOf(planRejections);
            if (!Set.of("pudding.prepare","wibee.prepare","dooji.prepare").containsAll(planRejections.keySet())
                    || planRejections.values().stream().anyMatch(n -> n < 1 || n > MAX_PLAN_REJECTIONS))
                throw new IllegalStateException("PLAN 교정 체크포인트 오류");
        }
        Draft(String syncId, long version, OffsetDateTime asOf, List<Map<String,Object>> validated,
              List<Map<String,Object>> history, List<Map<String,Object>> speeches,
              Map<String,AnalysisCalcCheckpoint> calculations, boolean commonAccepted) {
            this(syncId,version,asOf,validated,history,speeches,calculations,commonAccepted,Map.of());
        }
        Draft(String syncId, long version, OffsetDateTime asOf, List<Map<String,Object>> validated,
              List<Map<String,Object>> history, List<Map<String,Object>> speeches) {
            this(syncId,version,asOf,validated,history,speeches,Map.of(),!validated.isEmpty());
        }
        Draft withCalculation(String key, AnalysisCalcCheckpoint saved) {
            var next = new LinkedHashMap<>(calculations);
            next.put(key,saved);
            return new Draft(syncId,version,asOf,validated,history,speeches,next,commonAccepted,planRejections);
        }
        Draft withCommonAccepted() {
            return new Draft(syncId,version,asOf,validated,history,speeches,calculations,true,planRejections);
        }
        Draft withCandidates(List<Map<String,Object>> next) {
            return new Draft(syncId,version,asOf,next,history,speeches,calculations,commonAccepted,planRejections);
        }
        Draft withMeeting(List<Map<String,Object>> candidates, List<Map<String,Object>> turns,
                          List<Map<String,Object>> publicSpeeches) {
            return new Draft(syncId,version,asOf,candidates,turns,publicSpeeches,calculations,commonAccepted,planRejections);
        }
        Draft withPlanRejection(String key) {
            var next = new LinkedHashMap<>(planRejections);
            next.merge(key,1,Integer::sum);
            return new Draft(syncId,version,asOf,validated,history,speeches,calculations,commonAccepted,next);
        }
        Draft afterAnswer(AnalysisQuestionState.Pending pending) {
            // 답변이 들어간 요청의 지문은 바뀐다. 해당 계산 기록은 새 요청으로 넘기지 않는다.
            var next = new LinkedHashMap<>(calculations);
            if (pending.global()) next.clear();
            else next.remove(pending.asker()+".prepare");
            var rejected = new LinkedHashMap<>(planRejections);
            if (pending.global()) rejected.clear();
            else rejected.remove(pending.asker()+".prepare");
            return new Draft(syncId,version,asOf,validated,history,speeches,next,
                    commonAccepted && !pending.global(),rejected);
        }
        boolean hasExhaustedPlan() {
            return SEATS.stream().anyMatch(role -> planRejections.getOrDefault(role+".prepare",0) >= MAX_PLAN_REJECTIONS
                    && validated.stream().noneMatch(candidate -> role.equals(object(candidate.get("candidate")).get("agent_type"))));
        }

        Draft retryFailedCalculations() {
            // 명시적 고객 재시도만 종료된 단계의 한도를 초기화한다. 미완료·완료 단계는 보존한다.
            var next = new LinkedHashMap<>(calculations);
            next.entrySet().removeIf(e -> e.getValue().blocked());
            var rejected = new LinkedHashMap<>(planRejections);
            rejected.entrySet().removeIf(e -> e.getValue() >= MAX_PLAN_REJECTIONS);
            return new Draft(syncId,version,asOf,validated,history,speeches,next,commonAccepted,rejected);
        }
        @Override public String toString() { return "Draft[redacted]"; }
    }

    /** 병렬 역할 계산·후보 체크포인트를 하나의 순서로 병합한다. */
    private static final class Progress {
        private Draft draft;
        private final Consumer<Draft> checkpoint;
        Progress(Draft draft, Consumer<Draft> checkpoint) { this.draft=draft; this.checkpoint=checkpoint; }
        synchronized Draft current() { return draft; }
        synchronized void update(Function<Draft,Draft> change) {
            Draft next=change.apply(draft);
            checkpoint.accept(next);
            draft=next;
        }
        synchronized void calculation(String key,AnalysisCalcCheckpoint saved) {
            update(d -> d.withCalculation(key,saved));
        }
    }

    Published run(Prepared input, String syncId, Draft previous, Function<Request,WireResult> invoke,
                  Runnable checkLease, Consumer<Draft> checkpoint) {
        Scope scope = input.scope();
        Draft draft = previous != null && previous.version() == scope.dataVersion()
                && previous.asOf().isEqual(scope.asOf()) && previous.syncId().equals(syncId)
                ? previous : new Draft(syncId, scope.dataVersion(), scope.asOf(),
                    List.of(), List.of(), List.of());
        var progress = new Progress(draft,checkpoint);
        if (draft.commonAccepted() && draft.calculations().containsKey(input.analyze().key()))
            AnalysisCalcCheckpoint.restore(input.analyze(),draft.calculations().get(input.analyze().key()));
        var validatedInput = draft.validated().size() == SEATS.size() ? draft.validated()
                : validateCandidates(input, progress, invoke, checkLease);
        meeting.validateCandidates(scope, validatedInput);
        var day = scope.asOf().atZoneSameInstant(SEOUL).toLocalDate();
        var validated = new ArrayList<>(validatedInput);
        var cards = new ArrayList<>(validated.stream().map(c -> publicCard(c, day)).toList());
        var history = new ArrayList<>(draft.history());
        var speeches = new ArrayList<>(draft.speeches());
        require(validOpeningPrefix(cards, speeches) && history.size() == speeches.size(), "첫 발표 체크포인트 오류");
        for (int i = 0; i < history.size(); i++) {
            var turn = history.get(i);
            var speech = speeches.get(i);
            require(SEATS.get(i).equals(turn.get("speaker")) && "open".equals(turn.get("stage"))
                    && turn.get("turn_no") instanceof Number n && n.longValue() == i + 1
                    && Objects.equals(turn.get("speech_id"), speech.get("messageId"))
                    && Objects.equals(turn.get("text"), speech.get("message"))
                    && turn.get("responds_to") == null && List.of().equals(turn.get("evidence_ids")),
                    "저장된 첫 발표 불일치");
        }
        // 비공개 답변·근거 상세는 회의 또는 REST 발언에 복사하지 않는다.
        while (history.size() < OPENING_COUNT) {
            var request = meeting.next(scope, validated, SEATS, List.copyOf(history), List.of());
            var proposed = call(request, invoke, checkLease);
            guard.validateResponse(proposed.stage(), proposed.response(), null, request.evidenceIds());
            String speaker = role(proposed.role());
            int index = -1;
            for (int i = 0; i < cards.size(); i++) if (speaker.equals(cards.get(i).get("role"))) { index = i; break; }
            require(index >= 0, "첫 발표 후보 누락");
            var card = cards.get(index);
            String text = openingText(card);
            // 학생 고정 분석 표지면 Mock 시나리오 톤의 서버 문장을 쓴다. 금액은 같은 검산 카드에서만 가져온다.
            if (StudentFixedAnalysis.marker(proposed.role()).equals(proposed.response().get("text"))) {
                var script = StudentFixedAnalysis.script(card);
                var candidate = new LinkedHashMap<>(object(validated.get(index).get("candidate")));
                candidate.put("conditions", script.premises());
                candidate.put("advantages", script.advantages());
                candidate.put("downsides", script.drawbacks());
                var scripted = new LinkedHashMap<>(validated.get(index));
                scripted.put("candidate", candidate);
                validated.set(index, scripted);
                card = publicCard(scripted, day);
                cards.set(index, card);
                text = script.opening();
            }
            // 모델 자유 서술 대신 해당 역할의 검산된 공개 배분 항목과 서버 고정 문장만 사용한다.
            var safe = row("text", text, "responds_to", null, "evidence_ids", List.of());
            var frozen = meeting.freeze(request, new WireResult(proposed.requestId(), proposed.role(), proposed.stage(), safe), true);
            history.add(frozen);
            speeches.add(row("messageId", frozen.get("speech_id"), "seq", frozen.get("turn_no"), "role", speaker,
                    "stage", "OPENING", "message", frozen.get("text"),
                    "replyToMessageIds", List.of(), "candidateId", card.get("candidateId"), "evidenceSummaries", List.of()));
            progress.update(d -> d.withMeeting(List.copyOf(validated), List.copyOf(history), List.copyOf(speeches)));
        }
        checkLease.run();
        require(openingsComplete(cards, speeches), "첫 발표 미완료");
        return new Published(syncId, scope.dataVersion(), scope.asOf(), List.copyOf(cards), List.copyOf(speeches));
    }

    AnalysisOpinionProjection.Proposed opinion(AnalysisRunStore.OpinionWork work,
            BooleanSupplier modelEnabled, Function<Request,WireResult> invoke) {
        return AnalysisOpinionProjection.generate(assembler,meeting,work,modelEnabled,invoke);
    }

    static boolean openingsComplete(List<Map<String,Object>> cards, List<Map<String,Object>> speeches) {
        return speeches.size() == OPENING_COUNT && validOpeningPrefix(cards, speeches);
    }

    // 내부 후보의 금융/자료 버전 검증과 별개로 저장 및 조회 경로의 공개 카드/발언 결합을 확인한다.
    private static boolean validOpeningPrefix(List<Map<String,Object>> cards, List<Map<String,Object>> speeches) {
        if (cards.size() != OPENING_COUNT || speeches.size() > OPENING_COUNT) return false;
        var ids = new HashSet<Object>();
        var roles = new HashSet<Object>();
        var allowedRoles = SEATS.stream().map(AnalysisWorkflow::role).toList();
        for (var card : cards) {
            if (!(card.get("candidateId") instanceof String id) || id.isBlank() || !ids.add(id)
                    || !allowedRoles.contains(card.get("role"))
                    || !roles.add(card.get("role")) || !"VALID".equals(card.get("validationStatus"))
                    || !Boolean.TRUE.equals(card.get("selectable"))) return false;
        }
        var messageIds = new HashSet<String>();
        for (int i = 0; i < speeches.size(); i++) {
            var speech = speeches.get(i);
            String speaker = role(SEATS.get(i));
            var card = cards.stream().filter(c -> speaker.equals(c.get("role"))).findFirst().orElseThrow();
            if (!speaker.equals(speech.get("role")) || !"OPENING".equals(speech.get("stage"))
                    || !(speech.get("seq") instanceof Number n) || n.longValue() != i + 1
                    || !(speech.get("messageId") instanceof String id) || id.isBlank() || !messageIds.add(id)
                    || !Objects.equals(card.get("candidateId"), speech.get("candidateId"))
                    || !List.of().equals(speech.get("replyToMessageIds"))
                    || !(speech.get("message") instanceof String message) || message.isBlank()
                    || message.codePointCount(0, message.length()) > 90) return false;
        }
        return true;
    }

    /** 선택 배정 중 가장 큰 양수 행(없으면 전체 최대 행)을 소개한다. 합계·수익·비공개 이유를 추정하지 않는다. */
    static String openingText(Map<String,Object> card) {
        var lines = rows(card.get("lines")).stream()
                .filter(line -> amount(line.get("amountKrw")) > 0).toList();
        var order = Comparator.comparingLong((Map<String,Object> line) -> amount(line.get("amountKrw")))
                .thenComparing(line -> (String) line.get("category"))
                .thenComparing(line -> (String) line.get("timing"))
                .thenComparing(line -> (String) line.get("certainty"));
        var highlight = lines.stream().filter(AnalysisWorkflow::optionalOpeningLine).max(order)
                .orElseGet(() -> lines.stream().max(order)
                        .orElseThrow(() -> new IllegalStateException("첫 발표 배정 항목 누락")));
        String money = String.format(Locale.KOREA, "%,d원", amount(highlight.get("amountKrw")));
        boolean keep = "KEEP".equals(highlight.get("timing"));
        boolean conditional = "CONDITIONAL".equals(highlight.get("certainty"));
        String category = (String) highlight.get("category");
        String label = switch (category) {
            case "LIVING" -> conditional ? "절감 전제 생활비" : "생활비";
            case "EXTRA_CASH" -> "추가 여유금";
            case "REQUIRED_DEBT" -> "약정 상환";
            case "EXTRA_DEBT" -> "추가 대출 상환";
            case "SAVING" -> keep ? "적금 자동납입" : "적금 납입";
            case "INVESTMENT" -> keep ? "증권 정기이체" : "증권계좌 입금";
            default -> throw new IllegalStateException("첫 발표 항목 유형 오류");
        };
        String reason = switch (category) {
            case "LIVING" -> conditional ? "소비 절감이 전제야." : "이번 주기 지출을 위한 몫이야.";
            case "EXTRA_CASH" -> "생활비 외 여유금을 남기는 계획이야.";
            case "REQUIRED_DEBT" -> "약정 납부를 위한 몫이야.";
            case "EXTRA_DEBT" -> "추가로 갚는 계획이고 실행 전 확인이 필요해.";
            case "SAVING" -> keep ? "예정된 자동납입을 위한 몫이야." : "납입 계획이고 실행 전 확인이 필요해.";
            case "INVESTMENT" -> keep ? "예정된 계좌 이체용 몫이야." : "계좌 입금 계획이야. 매수는 아니야.";
            default -> throw new IllegalStateException("첫 발표 항목 유형 오류");
        };
        return switch ((String) card.get("role")) {
            case "PUDDING" -> "나는 " + label + "에 " + money + "을 잡아둔 안이야. " + reason;
            case "WIBEE" -> "내 안에서 눈여겨볼 건 " + label + " " + money + " 배정이야. " + reason;
            case "DOOJI" -> label + " " + money + " 배정! " + reason;
            default -> throw new IllegalStateException("첫 발표 역할 오류");
        };
    }

    private static boolean optionalOpeningLine(Map<String,Object> line) {
        return switch ((String) line.get("category")) {
            case "EXTRA_CASH", "EXTRA_DEBT" -> true;
            case "SAVING", "INVESTMENT" -> !"KEEP".equals(line.get("timing"));
            default -> false;
        };
    }

    AnalysisRevisionWorkflow.Result revise(Prepared input, AnalysisRunStore.RevisionWork work,
                                            BooleanSupplier modelEnabled, Function<Request,WireResult> invoke) {
        return new AnalysisRevisionWorkflow(assembler, guard, verifier).compare(input, work, modelEnabled, invoke);
    }

    private List<Map<String,Object>> validateCandidates(Prepared input, Progress progress, Function<Request,WireResult> invoke,
                                                        Runnable checkLease) {
        Draft draft=progress.current();
        Scope scope = input.scope();
        Request common = input.analyze();
        var context = object(common.payload().get("context"));
        var serverFacts = object(common.payload().get("server_fact_pack"));
        // 공통 분석이 이미 확정되었다면 서버 확정 사실과 검산 결과만 복원한다.
        List<Map<String,Object>> calculations;
        Map<String,Object> facts;
        if (draft.commonAccepted()) {
            calculations=AnalysisCalcCheckpoint.restore(common,draft.calculations().get(common.key()));
            facts=serverFacts;
            guard.validateFactPack(row("type","FACT_PACK","payload",facts),serverFacts,common.evidenceIds());
        } else {
            // 새 공통 분석만 고객의 검산된 소비계획을 모델 호출보다 먼저 확인한다.
            // 저장된 CALC는 기존 지문·종료 한도·복원 경로를 그대로 따른다.
            if (!draft.calculations().containsKey(common.key())) {
                var priority=VariableSpendingQuestion.prioritized(guard,input,common,draft.syncId());
                if (priority.isPresent()) {
                    checkLease.run();
                    throw new AnalysisQuestionState.Waiting(priority.orElseThrow());
                }
            }
            var commonCall = callWithCalculations(input, common, invoke, checkLease,progress);
            var factResponse = commonCall.response();
            if ("QUESTION".equals(factResponse.response().get("type")))
                throw new AnalysisQuestionState.Waiting(acceptModelQuestion(input, common, factResponse, draft.syncId()));
            require("FACT_PACK".equals(factResponse.response().get("type")), "공통 자료 생성 미완료");
            facts = guard.validateFactPack(factResponse.response(), serverFacts, common.evidenceIds());
            calculations=commonCall.calculations();
            var existing=progress.current().calculations().get(common.key());
            if(existing==null) {
                var accepted=AnalysisCalcCheckpoint.capture(common,calculations,Set.of(),CALC_CORRECTIONS,0,false);
                progress.update(d -> d.withCalculation(common.key(),accepted).withCommonAccepted());
            } else progress.update(Draft::withCommonAccepted);
        }
        var completed = new java.util.LinkedHashMap<String, Map<String,Object>>();
        for (var candidate : draft.validated()) {
            completed.put((String) object(candidate.get("candidate")).get("agent_type"), candidate);
        }
        var registered = calculations.stream().map(c -> c.get("calculation_id")).collect(java.util.stream.Collectors.toSet());
        for (Rule rule : input.rules()) {
            var refs = strings(rule.option().get("calculation_refs"));
            require(!refs.isEmpty() && registered.containsAll(refs), "요청 범위에 없는 검산 결과");
        }
        var missing = SEATS.stream().filter(role -> !completed.containsKey(role)).toList();
        // 이미 소진된 역할이 있으면 작업권만 바뀌어서는 분석/질문을 재개할 수 없다.
        if (progress.current().hasExhaustedPlan())
            throw planCorrectionsExhausted();
        var failures = new LinkedHashMap<String,RuntimeException>();
        var questions = new LinkedHashMap<String,AnalysisQuestionState.Pending>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var responses = new ExecutorCompletionService<WireResult>(workers);
            var pending = new LinkedHashMap<Future<WireResult>,Request>();
            for (String role : missing) {
                var request = assembler.prepare(scope, role, context, facts, input.answers(),
                        DoojiReductionQuestion.calculations(input,role,calculations),
                        DoojiReductionQuestion.localContext(input,role,context), common.evidenceIds());
                checkLease.run();
                // 각 역할의 추가 CALC 결과는 이 역할 요청 안에서만 유지한다.
                pending.put(responses.submit(() -> callWithCalculations(input, request, invoke, checkLease,progress).response()),request);
            }
            while (!pending.isEmpty()) {
                var finished = responses.take();
                var request = Objects.requireNonNull(pending.remove(finished),"역할 요청 누락");
                String role = request.key().substring(0,request.key().indexOf('.'));
                Map<String,Object> candidate;
                try {
                    WireResult proposal = finished.get();
                    boolean question="QUESTION".equals(proposal.response().get("type"));
                    var local=question?null:DoojiReductionQuestion.selected(input,role);
                    try {
                        if (question) {
                            questions.put(role, acceptModelQuestion(input, request, proposal, draft.syncId()));
                            continue;
                        }
                        candidate = verifier.verify(scope, role, context, proposal.response(), input.budget(),
                                local==null?input.rules():local.options().rules(), common.evidenceIds(),
                                local==null?input.existingFunds():local.options().funds(),
                                local==null?input.optionalAccountCaps():local.options().caps());
                    } catch (PlanRejected | RejectedModelQuestion rejected) {
                        // 명시적인 모델 PLAN/QUESTION 의미 거절만 같은 PREPARE 교정 한도에 포함한다.
                        // 원천/서버 오류·고객 API-17 답변·공통 ANALYZE는 이 경계 밖이다.
                        String key = request.key();
                        checkLease.run();
                        progress.update(d -> d.withPlanRejection(key));
                        int count = progress.current().planRejections().get(key);
                        if (rejected instanceof PlanRejected plan)
                            log.warn("AI_PLAN_REJECTED role={} reason={} rejectedAttempts={}",role,plan.reason(),count);
                        else log.warn("AI_QUESTION_REJECTED role={} rejectedAttempts={}",role,count);
                        if (count >= MAX_PLAN_REJECTIONS) throw planCorrectionsExhausted();
                        // 동일 완료 큐/체크포인트/작업권으로 실패 역할만 교정한다. 다른 후보는 보존한다.
                        pending.put(responses.submit(() -> callWithCalculations(input, request, invoke, checkLease,progress).response()),request);
                        continue;
                    }
                    AnalysisQuestionPolicy.verifyPreference(role, candidate, input.answers());
                    if(local!=null) DoojiReductionQuestion.markConditional(candidate,local);
                    var effectPort=local==null?input.calculationPort():local.port();
                    if(effectPort!=null) effectPort.attachEffects(candidate,local==null?input.rules():local.options().rules());
                } catch (ExecutionException e) {
                    failures.put(role,e.getCause() instanceof RuntimeException cause ? cause
                            : new IllegalStateException("후보 분석 호출 실패", e));
                    continue;
                } catch (RuntimeException e) {
                    failures.put(role,e);
                    continue;
                }
                completed.put(role, candidate);
                var validated = SEATS.stream().filter(completed::containsKey).map(completed::get).toList();
                progress.update(d -> d.withCandidates(validated));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("분석 작업 중단", e);
        }
        // 교정 소진은 다른 역할의 답변으로 해결되지 않는다. 반드시 실패를 먼저 안내한다.
        for (String role : SEATS) if (failures.get(role) instanceof PlanCorrectionsExhausted exhausted)
            throw exhausted;
        // 권한/운영 한도 차단을 다른 역할 질문으로 숨기거나 후속 전송으로 이어가지 않는다.
        for (String role : SEATS) if (failures.get(role) instanceof BusinessException failure
                && Set.of(ErrorCode.AI_ACCESS_DENIED, ErrorCode.AI_BUDGET_EXHAUSTED,
                        ErrorCode.AI_BUDGET_UNAVAILABLE, ErrorCode.AI_DISABLED).contains(failure.getErrorCode()))
            throw failure;
        // 그 밖의 질문 우선 정책은 유지한다. 복수 질문/일반 실패 모두 고정 좌석 순서로 결정한다.
        for (String role : SEATS) if (questions.containsKey(role))
            throw new AnalysisQuestionState.Waiting(questions.get(role));
        for (String role : SEATS) if (failures.containsKey(role)) throw failures.get(role);
        return SEATS.stream().map(completed::get).toList();
    }

    /** 모델이 제안한 질문의 의미 검증 실패는 고객 답변 오류가 아니라 재시도 가능한 AI 작업 실패다. */
    private AnalysisQuestionState.Pending acceptModelQuestion(Prepared input, Request request, WireResult response,
                                                              String syncId) {
        try {
            return AnalysisQuestionPolicy.accept(guard, input, request, response, syncId);
        } catch (BusinessException e) {
            if (e.getErrorCode() != ErrorCode.INVALID_ANSWER) throw e;
            // 모델 원문·고객 답변·금액을 오류 메시지로 반사하지 않는다.
            throw new RejectedModelQuestion();
        }
    }

    /** 질문 의미 검증에서 INVALID_ANSWER가 발생했을 때만 사용하는 내부 표지. */
    private static final class RejectedModelQuestion extends BusinessException {
        private RejectedModelQuestion() {
            super(ErrorCode.AI_CALL_FAILED, "AI가 제안한 질문을 검증할 수 없습니다.");
        }
    }

    record CompletedCall(WireResult response, List<Map<String,Object>> calculations) {}

    /** 같은 run/version/role/stage에 서버 계산 결과를 누적하고 동일 프롬프트를 재호출한다. */
    private CompletedCall callWithCalculations(Prepared input, Request initial, Function<Request,WireResult> invoke,
                                       Runnable checkLease, Progress progress) {
        int planRejections=progress.current().planRejections().getOrDefault(initial.key(),0);
        if (planRejections >= MAX_PLAN_REJECTIONS) throw planCorrectionsExhausted();
        var saved=progress.current().calculations().get(initial.key());
        var results=AnalysisCalcCheckpoint.restore(initial,saved);
        Set<String> seen=saved==null?Set.of():saved.signatures();
        int corrections=saved==null?CALC_CORRECTIONS:saved.remainingCorrections();
        int start=saved==null?0:saved.steps();
        var request = saved==null?initial:withCalculations(input,initial,results);
        for (int count = start; ; count++) {
            var response = call(planRejections>0?request.forPlanCorrection():request, invoke, checkLease);
            String type = (String)response.response().get("type");
            if ("BLOCKED".equals(type))
                throw new BusinessException(ErrorCode.INVALID_INPUT, "검증 자료를 확보할 수 없습니다.");
            if (!"CALC".equals(type)) return new CompletedCall(response, results);
            var roleLocal=DoojiReductionQuestion.selected(input,response.role());
            var port=roleLocal==null?input.calculationPort():roleLocal.port();
            if (port == null)
                throw new IllegalStateException("서버 CALC 재개 경로 누락");
            if (count >= MAX_CALC_STEPS) {
                // 한도에 도달한 작업은 작업권 교체만으로 재개되지 않는다.
                progress.calculation(initial.key(),AnalysisCalcCheckpoint.capture(initial,results,seen,corrections,count,true));
                throw new BusinessException(ErrorCode.AI_CALL_FAILED, "추가 계산 요청 한도에 도달했습니다.");
            }
            var step = port.calculate(request,response,results,seen,corrections);
            results = step.calculations();
            seen = step.seenSignatures();
            corrections = step.remainingCorrections();
            boolean blocked=step.action()==V5Continuation.CalculationAction.BLOCKED;
            // 서버 계산 결과/해시/횟수만 저장하고 모델 원문은 남기지 않는다.
            progress.calculation(initial.key(),AnalysisCalcCheckpoint.capture(initial,results,seen,corrections,count+1,blocked));
            if (blocked)
                throw new BusinessException(ErrorCode.AI_CALL_FAILED, "추가 계산 조건을 확인할 수 없습니다.");
            request=withCalculations(input,initial,results);
        }
    }

    private static final class PlanCorrectionsExhausted extends BusinessException {
        private PlanCorrectionsExhausted() {
            super(ErrorCode.AI_CALL_FAILED, "AI 배분안 또는 질문 교정 한도에 도달했습니다.");
        }
    }

    private static BusinessException planCorrectionsExhausted() {
        return new PlanCorrectionsExhausted();
    }

    private Request withCalculations(Prepared input,Request initial,List<Map<String,Object>> results) {
        var payload=new LinkedHashMap<>(initial.payload());
        payload.put("calculation_results",results);
        // 서버 원본 fact_pack/답변/옵션은 변경하지 않는다. 모든 재호출도 같은 요청 스키마를 검증한다.
        return assembler.checked(initial.key(),input.scope(),payload,initial.evidenceIds());
    }

    private static WireResult call(Request request, Function<Request,WireResult> invoke, Runnable checkLease) {
        checkLease.run();
        return callChecked(request, invoke);
    }

    private static WireResult callChecked(Request request, Function<Request,WireResult> invoke) {
        var response = invoke.apply(request);
        require(request.key().equals(response.role() + "." + response.stage()), "모델 응답 역할 또는 단계 불일치");
        return response;
    }

    static String role(Object wire) { return ((String) wire).toUpperCase(Locale.ROOT); }

    static String publicText(String stage) {
        return switch (stage) {
            case "challenge" -> "필수 재원을 반영한 점은 확인했어요.\n이 배분에서는 다른 선택에 남는 여유도 중요해요.\n고정안에서 그 차이를 같이 비교해 볼까요?";
            case "reply" -> "다른 선택에 남는 여유도 중요해요.\n이번 안은 확인된 원금과 필수 재원을 지켜요.\n별도 수정 전까지 현재 배분을 유지해요.";
            default -> throw new IllegalStateException("공개 발언 단계 오류");
        };
    }
}
