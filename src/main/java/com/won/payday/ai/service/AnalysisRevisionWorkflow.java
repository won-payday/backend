package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.*;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.AnalysisRunDtos.Change;
import com.won.payday.ai.dto.AnalysisRunDtos.EditLine;
import com.won.payday.ai.dto.AnalysisRunDtos.Impact;
import com.won.payday.ai.dto.AnalysisRunDtos.Issue;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** 선택 원안 및 수정안을 같은 원천에서 검산한다. 사용자 DTO는 금액·날짜 변경 요청일 뿐 금융 사실이 아니다. */
final class AnalysisRevisionWorkflow {
    private static final String MODEL_FAILED_NOTICE =
            "AI 비교 설명을 생성하지 못해 서버 검산 결과를 표시합니다.";

    private final V5RequestAssembler assembler;
    private final V5WireGuard guard;
    private final AnalysisCandidateVerifier verifier;
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();

    AnalysisRevisionWorkflow(V5RequestAssembler assembler, V5WireGuard guard, AnalysisCandidateVerifier verifier) {
        this.assembler = assembler;
        this.guard = guard;
        this.verifier = verifier;
    }

    record Result(Impact impact, Map<String,Object> checked) {}
    private record Rebuilt(Map<String,Object> checked, List<Map<String,Object>> calculations) {}
    private static final class InvalidEdit extends RuntimeException {}

    Result compare(AnalysisWorkflow.Prepared input, AnalysisRunStore.RevisionWork work,
                   BooleanSupplier modelEnabled,
                   Function<V5RequestAssembler.Request,V5ModelGateway.WireResult> invoke) {
        return compare(input, work, modelEnabled, invoke, false);
    }

    /** 원안 적용은 같은 옵션 ID의 최신 검산을 재사용한다. AI 호출이나 수정 미리보기 저장은 없다. */
    Result revalidateOriginal(AnalysisWorkflow.Prepared input, AnalysisRunStore.RevisionWork work) {
        return compare(input, work, () -> false, request -> {
            throw new IllegalStateException("최종 적용 중 AI 호출 금지");
        }, true);
    }

    private Result compare(AnalysisWorkflow.Prepared input, AnalysisRunStore.RevisionWork work,
                   BooleanSupplier modelEnabled,
                   Function<V5RequestAssembler.Request,V5ModelGateway.WireResult> invoke, boolean originalOnly) {
        var original = object(work.originalChecked().get("candidate"));
        var context = object(input.analyze().payload().get("context"));
        if (!work.work().lease().id().equals(input.scope().runId())
                || work.work().lease().revision() != input.scope().dataVersion()
                || work.work().budget() != input.budget()
                || !work.candidateId().toString().equals(original.get("plan_id"))
                || !"VALID".equals(work.originalChecked().get("validation_status"))
                || !same(context, original.get("context")))
            throw new BusinessException(ErrorCode.STALE_VERSION);
        String role = (String) original.get("agent_type");
        var local = DoojiReductionQuestion.selected(input, role);
        if (!Objects.equals(original.get("scenario_id"), local == null ? null : "dooji_reduction"))
            throw new BusinessException(ErrorCode.STALE_VERSION);
        var day = input.scope().asOf().atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate();
        var baseCalculations = rows(input.analyze().payload().get("calculation_results"));
        if (work.work().meeting() != null) {
            // 동일 조회 ID만 믿지 않고 이전 공통 입력의 지문도 검증한다.
            var checkpoint = work.work().meeting().calculations().get("common.analyze");
            if (checkpoint != null) AnalysisCalcCheckpoint.restore(input.analyze(), checkpoint);
        }
        if (local != null) baseCalculations = DoojiReductionQuestion.mergeCalculations(
                baseCalculations, local.options().sections().calculationResults());
        var rules = local == null ? input.rules() : local.options().rules();
        var funds = local == null ? input.existingFunds() : local.options().funds();
        var caps = local == null ? input.optionalAccountCaps() : local.options().caps();
        Rebuilt baseline;
        try {
            baseline = rebuild(input, original, Map.of(), rules, funds, caps, baseCalculations, day, false);
        } catch (InvalidEdit invalid) {
            throw new BusinessException(ErrorCode.STALE_VERSION);
        }
        // 재생성된 계산/검증 ID와 달리, 원안의 금액·날짜·약정·공개 줄은 불변이어야 한다.
        var baselineCard = AnalysisCandidateVerifier.publicCard(baseline.checked(), day);
        var originalCard=AnalysisCandidateVerifier.publicCard(work.originalChecked(),day);
        if (!same(work.originalLines(), baselineCard.get("lines"))
                || !same(originalCard.get("postDepositScore"),baselineCard.get("postDepositScore")))
            throw new BusinessException(ErrorCode.STALE_VERSION);
        var edits = new HashMap<String,EditLine>();
        for (var line : work.input().items()) {
            // 접수 단계에서 이미 중복을 차단한다. 저장 입력이 불일치해도 덮어쓰지 않는다.
            if (edits.putIfAbsent(line.lineId(), line) != null)
                throw new BusinessException(ErrorCode.INVALID_EDIT);
        }
        var changes = changes(work.originalLines(), edits);
        Rebuilt edited;
        try {
            edited = originalOnly ? baseline : rebuild(input, original, edits, rules, funds, caps, baseCalculations, day, true);
        } catch (InvalidEdit invalid) {
            var issue = new Issue(ErrorCode.INVALID_EDIT.getCode(), ErrorCode.INVALID_EDIT.getMessage(), false);
            return new Result(new Impact(0, null, work.originalLines(), draftLines(work.originalLines(), edits),
                    changes, false, List.of(), List.of("현재 검산 조건으로는 수정안을 적용할 수 없습니다."),
                    List.of(issue), AnalysisFinancialEffects.score(baselineCard), null, input.scope().asOf()), null);
        }
        // 미리보기의 금융 유효성은 Java 검산에서 결정한다. AI는 선택적 비교 설명 단계다.
        String modelNotice = null; // 의도적인 OFF는 고객 안내 없이 검산 결과만 반환한다.
        if (modelEnabled.getAsBoolean()) {
            var editedCandidate = object(edited.checked().get("candidate"));
            var originalCandidate = object(baseline.checked().get("candidate"));
            var calculationResults = new ArrayList<>(baseline.calculations());
            var calcIds = new HashSet<Object>();
            calculationResults.forEach(c -> calcIds.add(c.get("calculation_id")));
            for (var calc : edited.calculations()) {
                if (calcIds.add(calc.get("calculation_id"))) calculationResults.add(calc);
            }
            var wireChanges = new ArrayList<Map<String,Object>>();
            var oldItems = rows(originalCandidate.get("items"));
            var newItems = rows(editedCandidate.get("items"));
            for (var change : changes) {
                var evidence = new TreeSet<String>();
                for (var item : oldItems) if (change.lineId().equals(item.get("item_ref"))) evidence.addAll(strings(item.get("evidence_refs")));
                for (var item : newItems) if (change.lineId().equals(item.get("item_ref"))) evidence.addAll(strings(item.get("evidence_refs")));
                wireChanges.add(row("item_ref", change.lineId(), "change_krw", change.deltaKrw(), "evidence_ids", List.copyOf(evidence)));
            }
            var request = assembler.compare(input.scope(), originalCandidate, editedCandidate, List.copyOf(calculationResults),
                    row("executable", true, "blockers", List.of()), wireChanges, input.analyze().evidenceIds());
            // 요청 조립/계약 오류, 금융/작업권 불일치는 모델 응답 실패와 구분하여 그대로 전파한다.
            modelNotice = compareWithModel(request, changes, invoke);
        }
        // REST 호환 필드 benefits/tradeoffs는 증감 설명과 주의사항만 담는다.
        // 증가=이익, 감소=손해로 판단하지 않는다. FE의 중립 분류 기준은 changes.deltaKrw이다.
        var increases = changes.stream().filter(c -> c.deltaKrw() > 0)
                .map(Change::description).toList();
        var decreasesAndNotices = new ArrayList<>(changes.stream().filter(c -> c.deltaKrw() < 0)
                .map(Change::description).toList());
        if (!changes.isEmpty()) decreasesAndNotices.add("직접 실행 항목은 적용 및 실행 전에 최신 조건을 다시 확인해야 합니다.");
        if (modelNotice != null) decreasesAndNotices.add(modelNotice);
        var card = AnalysisCandidateVerifier.publicCard(edited.checked(), day);
        return new Result(new Impact(0, UUID.randomUUID().toString(), work.originalLines(), rows(card.get("lines")),
                changes, true, increases, List.copyOf(decreasesAndNotices), List.of(),
                AnalysisFinancialEffects.score(baselineCard), AnalysisFinancialEffects.score(card), input.scope().asOf()), edited.checked());
    }

    /**
     * 금융 검산과 별개로 공급자 실패/빈 응답/잘못된 비교 응답만 격리한다.
     * 임의 RuntimeException, 요청 계약 오류, 작업권 상실 및 stale 등은 성공으로 바꾸지 않는다.
     * 모델 원문과 실패 세부 정보는 저장하거나 공개하지 않는다.
     */
    private String compareWithModel(V5RequestAssembler.Request request, List<Change> changes,
                                    Function<V5RequestAssembler.Request,V5ModelGateway.WireResult> invoke) {
        try {
            var response = invoke.apply(request);
            if (response == null || !"common".equals(response.role()) || !"compare".equals(response.stage())
                    || response.response() == null) return MODEL_FAILED_NOTICE;
            try {
                guard.validateCompare(response.response(), request.evidenceIds(),
                        changes.stream().map(Change::lineId).collect(java.util.stream.Collectors.toSet()), Set.of());
            } catch (BusinessException invalidModelResponse) {
                if (invalidModelResponse.getErrorCode() == ErrorCode.INVALID_INPUT) return MODEL_FAILED_NOTICE;
                throw invalidModelResponse;
            }
            return null;
        } catch (BusinessException modelFailure) {
            return switch (modelFailure.getErrorCode()) {
                case AI_DISABLED -> null;
                case AI_CALL_FAILED, AI_EMPTY_RESPONSE -> MODEL_FAILED_NOTICE;
                default -> throw modelFailure;
            };
        }
    }

    private Rebuilt rebuild(AnalysisWorkflow.Prepared input, Map<String,Object> original, Map<String,EditLine> edits,
                            List<Rule> rules, Map<String,Map<String,Object>> funds, Map<String,Long> caps,
                            List<Map<String,Object>> baseCalculations, LocalDate day, boolean allowEdit) {
        var selected = new LinkedHashMap<String,Rule>();
        var itemIds = new HashMap<String,String>();
        var proposed = new ArrayList<Map<String,Object>>();
        var calculations = new ArrayList<>(baseCalculations);
        var usedAlternatives = new HashSet<String>();
        var accountDebits = new HashMap<String,Long>();
        long remaining = input.budget();
        for (var old : rows(original.get("items"))) {
            String lineId = (String) old.get("item_ref");
            var oldRule = rules.stream().filter(r -> Objects.equals(r.option().get("option_id"), old.get("option_id"))
                    && identity(r.option(), old)).toList();
            requireEdit(oldRule.size() == 1);
            var source = oldRule.getFirst();
            long oldAmount = amount(old.get("new_allocation_krw"));
            Long oldDay = old.get("execution_day") == null ? null : amount(old.get("execution_day"));
            var edit = edits.get(lineId);
            long value = edit == null ? oldAmount : edit.amountKrw();
            Long execution = edit == null ? oldDay : edit.executionDate() == null ? null
                    : ChronoUnit.DAYS.between(day, edit.executionDate());
            requireEdit(value >= 0 && value <= remaining);
            requireEdit(List.of().equals(old.get("existing_funding"))); // 선택 원금 정책: 기존 확보금 편입 금지
            boolean hold = Set.of("LIVING_RESERVE","EXTRA_CASH_RESERVE").contains(old.get("purpose"));
            boolean livingIncrease = allowEdit && source.required() && "LIVING_RESERVE".equals(old.get("purpose"))
                    && value > oldAmount;
            if (source.required()) requireEdit((value == oldAmount || livingIncrease) && Objects.equals(execution, oldDay));
            if (hold) requireEdit(execution == null);
            if (value == 0) {
                requireEdit(!source.required());
                continue;
            }
            if (!hold) requireEdit(execution != null && execution >= 0
                    && execution < amount(object(input.analyze().payload().get("context")).get("next_payday")));
            var matches = rules.stream().filter(r -> identity(r.option(), old)
                    && r.required() == source.required()
                    && (source.required() || !allowEdit ? Objects.equals(r.option().get("option_id"), old.get("option_id")) : true)
                    && fits(r, value, execution)).toList();
            Rule chosen;
            if (livingIncrease) {
                chosen = recalculateLiving(input, source, value, calculations);
            } else if (matches.size() == 1) chosen = matches.getFirst();
            else if (allowEdit && matches.isEmpty() && "SECURITIES_DEPOSIT".equals(old.get("purpose"))
                    && !source.required() && Objects.equals(execution, oldDay)) {
                chosen = recalculateSecurities(input, source, value, execution, caps, baseCalculations, calculations);
            } else throw new InvalidEdit();
            requireEdit(chosen != null);
            String optionId = chosen.limits().optionId();
            requireEdit(selected.putIfAbsent(optionId, chosen) == null && itemIds.putIfAbsent(optionId, lineId) == null);
            String alternative = chosen.limits().alternativeGroup();
            requireEdit(alternative == null || usedAlternatives.add(alternative));
            if (!hold && !chosen.required()) {
                String account = chosen.limits().accountRef();
                Long cap = caps.get(account);
                long total = amount(chosen.option().get("execution_total_krw"));
                long used = accountDebits.getOrDefault(account, 0L);
                requireEdit(cap != null && used <= cap && total <= cap - used);
                accountDebits.put(account, used + total);
            }
            remaining -= value;
            proposed.add(row("category", old.get("purpose"), "amount_krw", value,
                    "account_ref", chosen.limits().accountRef(), "execution_day", execution,
                    "evidence_ids", strings(chosen.option().get("evidence_ids"))));
        }
        requireEdit(remaining == 0 && !proposed.isEmpty());
        for (var rule : rules) {
            if (rule.required()) requireEdit(rule.limits() != null && selected.containsKey(rule.limits().optionId()));
        }
        var evidence = input.analyze().evidenceIds();
        var reply = row("type", "PLAN", "payload", row("items", proposed, "premises", List.of(),
                "benefit", "서버 수정 비교 검산", "tradeoff", "실행 전 조건 재확인", "evidence_ids", evidence.stream().sorted().toList()));
        var role = (String) original.get("agent_type");
        Map<String,Object> checked;
        try {
            checked = verifier.verify(input.scope(), role, object(input.analyze().payload().get("context")), reply,
                    input.budget(), List.copyOf(selected.values()), evidence, funds, caps);
            AnalysisQuestionPolicy.verifyPreference(role, checked, input.answers());
        } catch (BusinessException rejected) {
            if (rejected.getErrorCode() != ErrorCode.INVALID_INPUT && rejected.getErrorCode() != ErrorCode.INVALID_ANSWER) throw rejected;
            throw new InvalidEdit();
        }
        var candidate = object(checked.get("candidate"));
        for (var item : rows(candidate.get("items"))) {
            String lineId = itemIds.get(item.get("option_id"));
            if (lineId == null) throw new IllegalStateException("수정 검산 항목 연결 누락");
            item.put("item_ref", lineId);
        }
        if (!allowEdit) candidate.put("plan_id", original.get("plan_id"));
        var local = DoojiReductionQuestion.selected(input, role);
        if (local != null) DoojiReductionQuestion.markConditional(checked, local);
        var effectPort=local==null?input.calculationPort():local.port();
        if (effectPort!=null) effectPort.attachEffects(checked,List.copyOf(selected.values()));
        schema.validate("internal/validated-candidate", checked);
        var availableIds = calculations.stream().map(c -> c.get("calculation_id")).collect(java.util.stream.Collectors.toSet());
        if (!availableIds.containsAll(strings(checked.get("calculation_refs"))))
            throw new IllegalStateException("수정 비교 검산 근거 누락");
        return new Rebuilt(checked, List.copyOf(calculations));
    }

    /** 원안 생활비 하한을 유지하고 추가 확보액을 수정안에서만 다시 검산한다. */
    private Rule recalculateLiving(AnalysisWorkflow.Prepared input, Rule source, long value,
                                   List<Map<String,Object>> calculations) {
        var range = source.limits();
        requireEdit(range != null && range.minKrw() == range.maxKrw() && value > range.minKrw()
                && value <= input.budget() && range.executionDay() == null
                && source.option().get("execution_total_krw") == null
                && List.of().equals(source.option().get("existing_funding")));
        var option = new LinkedHashMap<>(source.option());
        String id = "cashflow-revision-" + UUID.randomUUID();
        // VERIFIED는 배정 검산 성공이지 실제 소비나 생활비 전망을 새로 확인했다는 의미가 아니다.
        var conditions = new ArrayList<>(strings(source.option().get("conditions")));
        conditions.add("고객 수정으로 늘린 총 생활비 배정액이며, 실제 지출액이나 새로 산정한 생활비 필요액이 아닙니다.");
        option.put("conditions", List.copyOf(conditions));
        option.put("new_allocation_krw", value);
        option.put("amount_range", row("min_krw", value, "max_krw", value, "step_krw", 1));
        option.put("calculation_refs", List.of(id));
        var calculation = row("request_id", id, "calculation_id", id,
                "context", object(input.analyze().payload().get("context")),
                "status", "CONDITIONAL".equals(option.get("validation_status")) ? "CONDITIONAL" : "VERIFIED",
                "amount_krw", value, "effects", List.of(), "option", null, "forecast", null,
                "asset_score", null, "blockers", List.of(), "evidence_refs", option.get("evidence_ids"));
        schema.validate("internal/calculation-result", calculation);
        calculations.add(calculation);
        return AnalysisFinancialInputs.rule(option);
    }

    /** 증권계좌 직접 입금의 검증된 범위 안에서만 새 정확한 입금 원금을 계산한다. 약정/날짜/상품 변경 없음. */
    private Rule recalculateSecurities(AnalysisWorkflow.Prepared input, Rule source, long value, Long execution,
                                       Map<String,Long> caps, List<Map<String,Object>> base,
                                       List<Map<String,Object>> calculations) {
        var refs = strings(source.option().get("calculation_refs"));
        if (refs.size() != 1) return null;
        var matches = base.stream().filter(c -> refs.getFirst().equals(c.get("calculation_id"))
                && c.get("option") instanceof Map<?,?>).toList();
        if (matches.size() != 1) return null;
        var originalCalc = matches.getFirst();
        var raw = object(originalCalc.get("option"));
        var range = object(raw.get("amount_range"));
        long min = amount(range.get("min_krw")), max = amount(range.get("max_krw")), step = amount(range.get("step_krw"));
        if (!"SECURITIES_DEPOSIT".equals(raw.get("purpose")) || !identity(raw, source.option())
                || !Objects.equals(raw.get("option_id"), source.option().get("option_id"))
                || execution == null || amount(raw.get("execution_day")) != execution
                || step <= 0 || value < min || value > max || value > amount(source.option().get("new_allocation_krw"))
                || (value - min) % step != 0
                || !"CONDITIONAL".equals(originalCalc.get("status")) || !List.of().equals(originalCalc.get("blockers"))
                || raw.get("obligation_ref") != null || !List.of().equals(raw.get("existing_funding"))) return null;
        String id = "calc-" + UUID.randomUUID();
        var option = new LinkedHashMap<>(source.option());
        option.put("new_allocation_krw", value);
        option.put("execution_total_krw", value);
        option.put("calculation_refs", List.of(id));
        option.put("amount_range", row("min_krw", value, "max_krw", value, "step_krw", 1));
        // 내부 계산 옵션의 원래 구조를 보존한다.
        var calculated = new LinkedHashMap<>(raw);
        for (String key : List.of("new_allocation_krw","execution_total_krw","calculation_refs","amount_range"))
            calculated.put(key, option.get(key));
        var context = object(input.analyze().payload().get("context"));
        var calculation = row("request_id", "req-" + UUID.randomUUID(), "calculation_id", id, "context", context,
                "status", "CONDITIONAL", "amount_krw", value, "effects", List.of(), "option", calculated,
                "forecast", null, "asset_score", null, "blockers", List.of(), "evidence_refs", calculated.get("evidence_refs"));
        schema.validate("internal/calculation-result", calculation);
        var admitted = AnalysisFinancialInputs.admissibleOptional(option, List.of(calculation), context, caps,
                input.budget(), Math.toIntExact(amount(context.get("next_payday"))));
        if (admitted == null) return null;
        calculations.add(calculation);
        return AnalysisFinancialInputs.rule(admitted);
    }

    private static boolean identity(Map<String,Object> option, Map<String,Object> old) {
        for (String key : List.of("purpose","account_ref","target_ref","obligation_ref"))
            if (!Objects.equals(option.get(key), old.get(key))) return false;
        return true;
    }

    private static boolean fits(Rule rule, long value, Long execution) {
        var range = rule.limits();
        return range != null && value >= range.minKrw() && value <= range.maxKrw()
                && (value - range.minKrw()) % range.stepKrw() == 0 && Objects.equals(range.executionDay(), execution);
    }

    private static List<Change> changes(List<Map<String,Object>> lines, Map<String,EditLine> edits) {
        var result = new ArrayList<Change>();
        for (var line : lines) {
            String id = (String) line.get("lineId");
            var edit = edits.get(id);
            if (edit == null) continue;
            long delta = edit.amountKrw() - amount(line.get("amountKrw"));
            String date = edit.executionDate() == null ? null : edit.executionDate().toString();
            if (delta != 0 || !Objects.equals(date, line.get("executionDate"))) {
                String label = switch ((String) line.get("category")) {
                    case "LIVING" -> "생활비";
                    case "EXTRA_CASH" -> "추가 여유금";
                    case "REQUIRED_DEBT" -> "약정 상환";
                    case "EXTRA_DEBT" -> "추가 대출 상환";
                    case "SAVING" -> "적금";
                    case "INVESTMENT" -> "증권계좌 입금";
                    default -> throw new IllegalStateException("수정 비교 항목 유형 오류");
                };
                String description = delta == 0 ? label + " 실행일 변경" :
                        String.format(java.util.Locale.KOREA, "%s 배정액 %,d원 %s", label, Math.abs(delta), delta > 0 ? "증가" : "감소");
                result.add(new Change(id, delta, description));
            }
        }
        return List.copyOf(result);
    }

    private static List<Map<String,Object>> draftLines(List<Map<String,Object>> lines, Map<String,EditLine> edits) {
        var result = new ArrayList<Map<String,Object>>();
        for (var line : lines) {
            var copy = new LinkedHashMap<>(line);
            var edit = edits.get(line.get("lineId"));
            if (edit != null) {
                copy.put("amountKrw", edit.amountKrw());
                copy.put("executionDate", edit.executionDate() == null ? null : edit.executionDate().toString());
            }
            copy.put("certainty", "UNKNOWN");
            copy.put("executionTotalKrw", null);
            copy.put("quoteRef", null);
            copy.put("effects", List.of());
            copy.put("conditions", List.of("미검증 수정 요청: 적용·실행 불가"));
            result.add(copy);
        }
        return List.copyOf(result);
    }

    private boolean same(Object a, Object b) {
        return sameJsonValues(schema.readObject(schema.writeJson(row("value", a))),
                schema.readObject(schema.writeJson(row("value", b))));
    }

    /** 저장/복원 시 숫자의 JSON 표현(scale/type)이 달라도 정확한 수치가 같으면 같은 원안이다.
     * 키/배열 순서/null/문자열은 그대로 비교하며 실제 수치 변경에는 허용 오차를 두지 않는다. */
    static boolean sameJsonValues(Object a, Object b) {
        if (a instanceof Number left && b instanceof Number right)
            return new java.math.BigDecimal(left.toString()).compareTo(new java.math.BigDecimal(right.toString()))==0;
        if (a instanceof Map<?,?> left && b instanceof Map<?,?> right)
            return left.keySet().equals(right.keySet()) && left.keySet().stream()
                    .allMatch(k -> sameJsonValues(left.get(k),right.get(k)));
        if (a instanceof List<?> left && b instanceof List<?> right) {
            if (left.size()!=right.size()) return false;
            for (int i=0;i<left.size();i++) if (!sameJsonValues(left.get(i),right.get(i))) return false;
            return true;
        }
        return Objects.equals(a,b);
    }

    private static void requireEdit(boolean condition) {
        if (!condition) throw new InvalidEdit();
    }
}
