package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.*;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5RequestAssembler.require;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.service.V5ModelGateway.WireResult;
import com.won.payday.ai.service.V5RequestAssembler.Request;
import com.won.payday.ai.service.V5RequestAssembler.Scope;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class AnalysisWorkflow {
    static final List<String> SEATS = List.of("pudding", "wibee", "dooji");
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final V5RequestAssembler assembler;
    private final V5WireGuard guard;
    private final V5MeetingProjection meeting;
    private final AnalysisCandidateVerifier verifier;

    record Prepared(Scope scope, Request analyze, long budget, List<Rule> rules, V5References.Saved aliases,
                    Map<String,Map<String,Object>> existingFunds, List<V5InputProjection.ScopedAnswer> answers) {}
    record Published(long version, OffsetDateTime dataAsOf, List<Map<String,Object>> candidates,
                     List<Map<String,Object>> speeches) {}
    record Draft(String syncId, long version, OffsetDateTime asOf, List<Map<String,Object>> validated,
                 List<Map<String,Object>> history, List<Map<String,Object>> speeches) {
        @Override public String toString() { return "Draft[redacted]"; }
    }

    Published run(Prepared input, String syncId, Draft previous, Function<Request,WireResult> invoke,
                  Runnable checkLease, Consumer<Draft> checkpoint) {
        Scope scope = input.scope();
        Draft draft = previous != null && previous.version() == scope.dataVersion()
                && previous.asOf().isEqual(scope.asOf()) && previous.syncId().equals(syncId)
                ? previous : new Draft(syncId, scope.dataVersion(), scope.asOf(),
                    validateCandidates(input, invoke, checkLease), List.of(), List.of());
        var validated = draft.validated();
        var day = scope.asOf().atZoneSameInstant(SEOUL).toLocalDate();
        var cards = validated.stream().map(c -> publicCard(c, day)).toList();
        var history = new ArrayList<>(draft.history());
        var speeches = new ArrayList<>(draft.speeches());
        checkpoint.accept(draft);
        // 비공개 답변·근거 상세는 회의 또는 REST 발언에 복사하지 않는다.
        while (history.size() < 9) {
            var request = meeting.next(scope, validated, SEATS, List.copyOf(history), List.of());
            var proposed = call(request, invoke, checkLease);
            var reference = request.payload().get("referenced_speech") instanceof Map<?,?> r ? r.get("speech_id") : null;
            guard.validateResponse(proposed.stage(), proposed.response(), reference, request.evidenceIds());
            String stage = proposed.stage();
            // 공개 의미를 자동 검증할 수 없는 자유 서술은 서버가 검증할 수 있는 정해진 문장으로 바꾼다.
            var safe = new java.util.LinkedHashMap<>(proposed.response());
            safe.put("text", publicText(stage));
            safe.put("evidence_ids", List.of());
            var frozen = meeting.freeze(request, new WireResult(proposed.requestId(), proposed.role(), stage, safe), true);
            history.add(frozen);
            String speaker = role(frozen.get("speaker"));
            var card = cards.stream().filter(c -> speaker.equals(c.get("role"))).findFirst().orElseThrow();
            speeches.add(row("messageId", frozen.get("speech_id"), "seq", frozen.get("turn_no"), "role", speaker,
                    "stage", "open".equals(stage) ? "OPENING" : role(stage), "message", frozen.get("text"),
                    "replyToMessageIds", reference == null ? List.of() : List.of(reference), "candidateId",
                    card.get("candidateId"), "evidenceSummaries", List.of()));
            checkpoint.accept(new Draft(syncId, scope.dataVersion(), scope.asOf(), validated,
                    List.copyOf(history), List.copyOf(speeches)));
        }
        return new Published(scope.dataVersion(), scope.asOf(), cards, List.copyOf(speeches));
    }

    private List<Map<String,Object>> validateCandidates(Prepared input, Function<Request,WireResult> invoke,
                                                        Runnable checkLease) {
        Scope scope = input.scope();
        Request common = input.analyze();
        var context = object(common.payload().get("context"));
        var serverFacts = object(common.payload().get("server_fact_pack"));
        var factResponse = call(common, invoke, checkLease);
        require("FACT_PACK".equals(factResponse.response().get("type")), "공통 자료 생성 미완료");
        var facts = guard.validateFactPack(factResponse.response(), serverFacts, common.evidenceIds());

        var preps = SEATS.stream().map(role -> assembler.prepare(scope, role, context, facts, input.answers(),
                rows(common.payload().get("calculation_results")), null, common.evidenceIds())).toList();
        var validated = new ArrayList<Map<String,Object>>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = workers.invokeAll(preps.stream()
                    .<java.util.concurrent.Callable<WireResult>>map(r -> () -> call(r, invoke, checkLease)).toList());
            for (int i = 0; i < SEATS.size(); i++) {
                WireResult proposal = pending.get(i).get();
                validated.add(verifier.verify(scope, SEATS.get(i), context, proposal.response(), input.budget(),
                        input.rules(), common.evidenceIds(), input.existingFunds()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("분석 작업 중단", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException failure) throw failure;
            throw new IllegalStateException("후보 분석 호출 실패", e);
        }

        return List.copyOf(validated);
    }

    private static WireResult call(Request request, Function<Request,WireResult> invoke, Runnable checkLease) {
        checkLease.run();
        var response = invoke.apply(request);
        require(request.key().equals(response.role() + "." + response.stage()), "모델 응답 역할 또는 단계 불일치");
        return response;
    }

    static String role(Object wire) { return ((String) wire).toUpperCase(Locale.ROOT); }

    static String publicText(String stage) {
        return switch (stage) {
            case "open" -> "필수 재원을 먼저 확보하고, 선택한 월급 배분액을 모두 반영했어요.";
            case "challenge" -> "필수 재원을 반영한 점은 확인했어요.\n이 배분에서는 다른 선택에 남는 여유도 중요해요.\n고정안에서 그 차이를 같이 비교해 볼까요?";
            case "reply" -> "다른 선택에 남는 여유도 중요해요.\n이번 안은 확인된 원금과 필수 재원을 지켜요.\n별도 수정 전까지 현재 배분을 유지해요.";
            default -> throw new IllegalStateException("공개 발언 단계 오류");
        };
    }
}
