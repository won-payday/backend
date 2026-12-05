package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.*;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5WireGuard.AllowedOptionRange;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.service.V5RequestAssembler.Scope;
import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.expense.service.ScheduledSecuritiesTransfers;
import com.won.payday.global.domain.FinanceEnums.Certainty;
import com.won.payday.member.service.OnboardingService;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import java.time.LocalDate;
import com.won.payday.payday.service.PayrollCalendar;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AnalysisFinancialInputs {
    private final OnboardingService onboarding;
    private final VerifiedTransactionReader verified;
    private final FinancialDataQueryService query;
    private final V5RequestAssembler assembler;
    private final V5CashflowProjection cashflow;
    private final V5DebtAnalysis debts;
    private final V5SavingInvestmentAnalysis investments;
    private final MockMydataService mydata;
    private final PlannedCashflowRepository planned;
    private final ScheduledSecuritiesTransfers securities;
    private final AnalysisCalculationRouter calculationRouter;
    private final LocalDate comparisonEnd;
    static final String SELECTED_PRINCIPAL_POLICY = "selected-principal-v2";

    AnalysisFinancialInputs(OnboardingService onboarding, VerifiedTransactionReader verified,
                            FinancialDataQueryService query, V5RequestAssembler assembler,
                            V5CashflowProjection cashflow, V5DebtAnalysis debts, V5SavingInvestmentAnalysis investments,
                            MockMydataService mydata, PlannedCashflowRepository planned, ScheduledSecuritiesTransfers securities,
                            AnalysisCalculationRouter calculationRouter, @Value("${payday.analysis.comparison-end-date:}") String comparisonEnd) {
        this.onboarding = onboarding;
        this.verified = verified;
        this.query = query;
        this.assembler = assembler;
        this.cashflow = cashflow;
        this.debts = debts;
        this.investments = investments;
        this.mydata = mydata;
        this.planned = planned;
        this.securities = securities;
        this.calculationRouter = calculationRouter;
        this.comparisonEnd = comparisonEnd.isBlank() ? null : LocalDate.parse(comparisonEnd);
    }

    static final class MissingComparisonDate extends RuntimeException {}

    // 내부 진단값. 후보 생성/거래 승인과 구분하며 미확인 원천은 부족액 0원으로 처리하지 않는다.
    record BudgetShortfall(long selectedKrw, long mandatoryKrw) {
        BudgetShortfall {
            if (selectedKrw <= 0 || mandatoryKrw <= selectedKrw)
                throw new IllegalArgumentException("필수 배정 부족액 범위 오류");
        }
        long amountKrw() { return Math.subtractExact(mandatoryKrw, selectedKrw); }
    }
    record Loaded(V5References.Saved aliases, AnalysisWorkflow.Prepared prepared, String syncId,
                  BudgetShortfall shortfall) {
        Loaded(V5References.Saved aliases, AnalysisWorkflow.Prepared prepared, String syncId) {
            this(aliases, prepared, syncId, null);
        }
    }
    private record Preparation(AnalysisWorkflow.Prepared prepared, BudgetShortfall shortfall) {}

    @Transactional
    public Loaded load(AnalysisRunStore.Work work) {
        long owner = work.lease().owner();
        if (!onboarding.entry(owner).completed()) return new Loaded(work.aliases(), null, null);
        var batch = verified.read(owner);
        if (batch.sourceAsOf() == null) return new Loaded(work.aliases(), null, null);
        if (!work.questions().matches(batch.syncId(), batch.sourceAsOf()))
            return new Loaded(work.aliases(), null, null);
        var scope = new Scope(owner, work.lease().id(), work.lease().revision(), batch.sourceAsOf());
        var proof = mydata.requireVerifiedSync(owner);
        if (!proof.syncId().equals(batch.syncId()) || !proof.sourceAsOf().isEqual(batch.sourceAsOf()))
            return new Loaded(work.aliases(), null, null);
        var snapshot = query.readVerified(proof);
        var refs = new V5References(owner, scope.runId(), scope.dataVersion(), scope.asOf());
        if (work.aliases() != null && scope.asOf().isEqual(work.aliases().asOf())) refs.restore(work.aliases());
        assembler.registerSources(scope, snapshot, refs);
        if (!proof.equals(mydata.requireVerifiedSync(owner))) return new Loaded(work.aliases(), null, null);
        var scheduled = securities.read(owner, proof, planned.findAllOwnedByUserId(owner));
        var result = prepare(work, scope, snapshot, refs, batch, scheduled);
        return new Loaded(refs.save(), result == null ? null : result.prepared(), batch.syncId(),
                result == null ? null : result.shortfall());
    }

    private Preparation prepare(AnalysisRunStore.Work work, Scope scope, FinancialSnapshot data,
                                               V5References refs, VerifiedTransactionReader.Batch batch,
                                               List<ScheduledSecuritiesTransfers.Schedule> scheduled) {
        var today = scope.asOf().atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate();
        var salary = data.bankTransactions().stream().filter(t -> Objects.equals(t.id(), work.deposit()))
                .findFirst().orElse(null);
        if (salary == null || !V5ReservationProjection.isSalary(salary)) return null;
        var setting = data.paydaySettings().stream().filter(s -> Objects.equals(s.salaryAccountId(), salary.accountId()))
                .findFirst().orElse(null);
        if (setting == null || setting.livingAccountId() == null) return null;
        LocalDate next = nextPayday(today, salary.transDate(), setting);
        if (comparisonEnd == null) throw new MissingComparisonDate();
        if (next == null || comparisonEnd.isBefore(next)) return null;
        // 동일 원천의 별도 필수 투자 배정이 검증된 경우만 생활비 전망에서 제외한다.
        var recurringInvestment = recurringInvestmentOptions(data, scheduled, refs, today, next, salary.accountId());
        if (recurringInvestment == null) return null;
        var verifiedSecurities = verifiedSecuritiesFlowIds(data, scheduled, next);
        if (verifiedSecurities == null) return null;
        // 미확인 가용 기존 잔액과 장래 유입은 보수적으로 빼고, 합성 확보금은 일반 경로에서 인정하지 않는다.
        var inputs = new V5CashflowProjection.VerifiedInputs(next, today, batch.decisions(), Map.of(),
                verifiedVariableFlowIds(data, today, next), Set.of(), true, true, Optional.empty(), verifiedSecurities);
        var observed = cashflow.project(scope, data, work.deposit(), work.budget(), refs, inputs);
        if (observed.calculation().unresolved() || observed.calculation().baseline().mandatoryNeedKrw() == null) return null;
        var recurringSaving = V5SavingInvestmentAnalysis.mandatorySavings(data, refs, observed, today, next, salary.accountId());
        if (recurringSaving == null) return null;
        var recurring = new ArrayList<>(recurringInvestment);
        recurring.addAll(recurringSaving);
        long recurringTotal=0;
        for (var transfer:recurring)
            recurringTotal=Math.addExact(recurringTotal,amount(transfer.get("new_allocation_krw")));
        var observedChoices=VariableSpendingQuestion.choices(observed.calculation(),recurringTotal,work.budget());
        // 서버가 발급했던 관측 기준 두 개를 현재 원천으로 다시 검증한 뒤 고객 계획을 반영한다.
        var confirmedPlan=VariableSpendingQuestion.confirmedPlan(work.questions(),scope,observedChoices,refs);
        var living=confirmedPlan.isPresent()
                ?cashflow.project(scope,data,work.deposit(),work.budget(),refs,inputs,confirmedPlan):observed;
        var baseline=living.calculation().baseline();
        if(living.calculation().unresolved() || baseline.mandatoryNeedKrw()==null) return null;
        // 변동생활비 전망만 바뀐다. 자동 납입·정기이체 원천은 동일하다.
        // 원금 부족 여부와 관계없이 기존 필수 배정을 끝까지 검증한다.
        long mandatory = baseline.mandatoryNeedKrw();
        for (var transfer : recurring) mandatory = Math.addExact(mandatory, amount(transfer.get("new_allocation_krw")));
        if(confirmedPlan.isPresent()) VariableSpendingQuestion.verifyRecalculated(
                confirmedPlan.get(),baseline,mandatory,observedChoices);
        var context = row("run_id", scope.runId().toString(), "snapshot_id", work.snapshot().toString(),
                "revision", scope.dataVersion(), "data_version", scope.dataVersion(),
                "contract_version", "5.0.0-review", "calculation_policy_version", SELECTED_PRINCIPAL_POLICY,
                "score_policy_version", AssetCompositionCalculator.POLICY, "currency", "KRW",
                "rate_unit", "DECIMAL_RATIO", "tax_basis", "UNKNOWN", "timezone", "Asia/Seoul",
                "next_payday", refs.day(next), "comparison_end_day", refs.day(comparisonEnd));
        var debt = debts.prepare(scope, data, refs, context, living);
        // 약정 의무의 검증된 합계가 생활비 계산의 대출 부분과 일치해야 한다.
        if (!Objects.equals(debt.projection().mandatoryNewKrw(),
                Math.subtractExact(baseline.mandatoryNeedKrw(), baseline.newLivingNeedKrw()))) return null;
        // 부족액을 확정하려면 정상 경로와 동일하게 대출 의무와 재원을 검증해야 한다.
        var required = requiredOptions(row("obligations", debt.obligations(), "existing_funds", living.existingFunds()),
                baseline, refs.ref("bank", setting.livingAccountId()), refs.day(next));
        if (required == null) return null;
        // 두 전망 모두 같은 대출 약정 및 필수 배정을 충족해야 질문 선택지로 사용할 수 있다.
        if (!observedChoices.isEmpty()) {
            var obligationFacts=row("obligations",debt.obligations(),"existing_funds",living.existingFunds());
            String account=refs.ref("bank",setting.livingAccountId());
            if (requiredOptions(obligationFacts,observed.calculation().baseline(),account,refs.day(next))==null
                    || requiredOptions(obligationFacts,observed.calculation().upper(),account,refs.day(next))==null) {
                if(VariableSpendingQuestion.answered(work.questions()))
                    throw new com.won.payday.global.exception.BusinessException(com.won.payday.global.exception.ErrorCode.STALE_VERSION);
                observedChoices=List.of();
            }
        }
        if (mandatory > work.budget())
            return new Preparation(null, new BudgetShortfall(work.budget(), mandatory));
        long remaining = Math.subtractExact(work.budget(), mandatory);
        // 이미 검증한 필수 저축·투자 KEEP까지 차감한 금액으로 선택 옵션을 최초 계산한다.
        var saving = investments.prepare(scope, data, refs, context, living, work.deposit(), remaining);
        var money = new LinkedHashMap<>(living.factFields());
        money.put("available_allocation_krw", work.budget());
        money.put("current_asset_score", saving.currentAssetScore());
        money.put("mandatory_need_krw", work.budget() - remaining);
        var obligations = new ArrayList<>(living.obligations());
        obligations.addAll(living.optionalSavings());
        var fact = row("as_of", 0, "facts", money, "forecasts", living.forecasts(), "global_constraints", List.of(),
                "obligations", obligations, "existing_funds", living.existingFunds(), "discretionary_krw", remaining,
                "options", List.of(), "unknowns", living.unknowns(), "evidence_ids", refs.evidenceIds().stream().sorted().toList());
        var projected = V5CashflowInputRows.project(data, refs, salary, next, batch.decisions(),
                living, debt.obligations(), recurringInvestment);
        // 실제 거래/예정 지출/청구 투영에서 등록한 근거도 같은 요청의 허용 목록에 포함한다.
        fact.put("evidence_ids", refs.evidenceIds().stream().sorted().toList());
        var base = new V5RequestAssembler.Sections(projected.cycles(), projected.flows(), projected.bills(), List.of(),
                living.forecastPolicyRef(), Map.of(), Map.of(), work.budget(), fact, List.of());
        var sections = investments.combine(scope, refs, debts.combine(scope, refs, base, debt), saving);
        if (sections.serverFactPack() == null) return null;
        var common=assembleOptions(sections,required,recurring,baseline,work.budget(),remaining,
                refs.ref("bank",salary.accountId()),refs,context,debt,refs.day(next));
        var combined=common.facts();
        var merged=common.sections();
        var rules=common.rules();
        var funds=common.funds();
        var caps=common.caps();
        // 개인 절감은 공통의 고객 확인 소비계획 또는 현금 조건과 조합하지 않는다.
        DoojiReductionQuestion.Offer reduction=null;
        if(living.calculation().reduction()!=null && work.questions().answers().stream()
                .noneMatch(d->d.pending().global() && d.amount()!=null)) {
            var localRefs=refs.fork();
            var localLiving=V5CashflowProjection.localReduction(living,localRefs);
            if(localLiving!=null) {
                var localBaseline=localLiving.calculation().baseline();
                long localMandatory=Math.addExact(localBaseline.mandatoryNeedKrw(),recurringTotal);
                long localRemaining=Math.subtractExact(work.budget(),localMandatory);
                if(localRemaining>remaining) {
                    var localDebt=debts.prepare(scope,data,localRefs,context,localLiving);
                    var localRequired=requiredOptions(row("obligations",localDebt.obligations(),
                            "existing_funds",localLiving.existingFunds()),localBaseline,
                            localRefs.ref("bank",setting.livingAccountId()),localRefs.day(next));
                    if(localRequired!=null && localDebt.obligations().equals(debt.obligations())
                            && Objects.equals(localDebt.projection().mandatoryNewKrw(),debt.projection().mandatoryNewKrw())) {
                        var localSaving=investments.prepare(scope,data,localRefs,context,localLiving,work.deposit(),localRemaining);
                        var localMoney=new LinkedHashMap<>(localLiving.factFields());
                        localMoney.put("available_allocation_krw",work.budget());
                        localMoney.put("current_asset_score",localSaving.currentAssetScore());
                        localMoney.put("mandatory_need_krw",localMandatory);
                        var localFact=row("as_of",0,"facts",localMoney,"forecasts",localLiving.forecasts(),
                                "global_constraints",List.of(),"obligations",obligations,"existing_funds",localLiving.existingFunds(),
                                "discretionary_krw",localRemaining,"options",List.of(),"unknowns",localLiving.unknowns(),
                                "evidence_ids",localRefs.evidenceIds().stream().sorted().toList());
                        var localBase=new V5RequestAssembler.Sections(base.completedSalaryCycles(),base.plannedFlows(),
                                base.cardBills(),base.priorUnexecuted(),base.forecastPolicyRef(),Map.of(),Map.of(),work.budget(),
                                localFact,List.of());
                        var localSections=investments.combine(scope,localRefs,debts.combine(scope,localRefs,localBase,localDebt),localSaving);
                        // 새 원천/근거를 개인 시나리오가 만들어 공통 가명표를 바꾸면 사용하지 않는다.
                        if(localSections.serverFactPack()!=null && localRefs.evidenceIds().equals(refs.evidenceIds())) {
                            var local=assembleOptions(localSections,localRequired,recurring,localBaseline,work.budget(),
                                    localRemaining,localRefs.ref("bank",salary.accountId()),localRefs,context,localDebt,localRefs.day(next));
                            var localPort=calculationRouter.bind(scope,data,localRefs,context,localDebt,localSaving,
                                    local.sections(),local.rules());
                            reduction=DoojiReductionQuestion.offer(scope,context,work.budget(),living.calculation().reduction(),
                                    common,local,localPort,refs.evidenceIds());
                        }
                    }
                }
            }
        }
        var answers = AnalysisQuestionPolicy.restore(work.questions(), scope, context, rules, funds, caps,
                refs.evidenceIds(), work.budget(),observedChoices,rows(merged.debt().get("quotes")),merged.calculationResults(),reduction);
        AnalysisQuestionPolicy.applyGlobalConstraints(combined, answers);
        var request = assembler.analyze(scope, data, work.deposit(), work.budget(), context, refs, merged, answers, Optional.empty());
        // 실제로 선택 가능한 두 관측 기준만 공통 분석에 전달한다. 역할별 PREPARE에는 전달하지 않는다.
        var payload=new LinkedHashMap<>(request.payload());
        var cashflowPayload=new LinkedHashMap<>(object(payload.get("cashflow")));
        cashflowPayload.put("variable_plan_choices",VariableSpendingQuestion.mayAsk(answers)?observedChoices:List.of());
        payload.put("cashflow",cashflowPayload);
        request=assembler.checked("common.analyze",scope,payload,request.evidenceIds());
        var calcPort = calculationRouter.bind(scope, data, refs, context, debt, saving, merged, rules);
        return new Preparation(new AnalysisWorkflow.Prepared(scope, request, work.budget(), rules, refs.save(),
                funds, answers, caps, calcPort,reduction), null);
    }

    record Options(Map<String,Object> facts,V5RequestAssembler.Sections sections,List<Rule> rules,
                   Map<String,Map<String,Object>> funds,Map<String,Long> caps) {}

    private static Options assembleOptions(V5RequestAssembler.Sections sections,List<Map<String,Object>> required,
            List<Map<String,Object>> recurring,LivingCashflowCalculator.Scenario baseline,long budget,long remaining,
            String salaryAccount,V5References refs,Map<String,Object> context,V5DebtAnalysis.Prepared debt,int nextDay) {
        var combined = new LinkedHashMap<>(sections.serverFactPack());
        var funds = rows(combined.get("existing_funds")).stream()
                .collect(Collectors.toUnmodifiableMap(f -> (String) f.get("earmark_ref"), Function.identity()));
        var options = new ArrayList<>(required);
        if("dooji_reduction".equals(baseline.id())) {
            for(var option:options) if("LIVING_RESERVE".equals(option.get("purpose"))) {
                option.put("scenario_id",baseline.id());
                option.put("certainty","conditional");
                option.put("conditions",List.of("고객이 선택한 조건부 절감 전망에 따른 생활비입니다. 실제 지출은 아닙니다."));
                option.put("validation_status","CONDITIONAL");
            }
        }
        options.addAll(recurring);
        combined.put("global_constraints", recurring.stream().map(o ->
                row("constraint_id", o.get("option_id"), "scope", "GLOBAL", "owner_agent", null, "scenario_id", null,
                        "description", isScheduledSaving(o) ? "기존 적금 자동납입 예정액을 필수 저축으로 확보해야 합니다."
                                : "기관에 등록된 이 증권계좌 정기이체의 신규 재원을 투자 배분에 포함해야 합니다.",
                        "evidence_ids", o.get("evidence_ids"))).toList());
        var combinedAmounts = new LinkedHashMap<>(object(combined.get("facts")));
        combinedAmounts.put("mandatory_need_krw", budget - remaining);
        combined.put("facts", combinedAmounts);
        combined.put("discretionary_krw", remaining);
        combined.put("evidence_ids", refs.evidenceIds().stream().sorted().toList());
        if (remaining > 0) options.add(hold("EXTRA_CASH_RESERVE", salaryAccount, remaining,
                1L, baseline.evidenceIds()));
        var calculations = new ArrayList<>(sections.calculationResults());
        for (var option : options) {
            String id = strings(option.get("calculation_refs")).getFirst();
            calculations.add(row("request_id", id, "calculation_id", id, "context", context, "status",
                    "CONDITIONAL".equals(option.get("validation_status"))?"CONDITIONAL":"VERIFIED",
                    "amount_krw", option.get("new_allocation_krw"), "effects", List.of(), "option", null,
                    "forecast", null, "asset_score", null, "blockers", List.of(), "evidence_refs", option.get("evidence_ids")));
        }
        // 이미 검산한 급여 출금계좌 한도와 전체 필수 배정 후 선택 예산 중 작은 금액만 허용한다.
        var caps = new LinkedHashMap<String,Long>();
        final long optionalRemaining = remaining;
        debt.projection().accountBudgetCaps().forEach((account, cap) -> caps.put(account, Math.min(cap, optionalRemaining)));
        for (var option : rows(combined.get("options"))) {
            var admitted = admissibleOptional(option, calculations, context, caps, remaining, nextDay);
            if (admitted != null) options.add(admitted);
        }
        combined.put("options", options.stream().filter(o -> o.get("amount_range") != null).toList());
        var merged = new V5RequestAssembler.Sections(sections.completedSalaryCycles(), sections.plannedFlows(),
                sections.cardBills(), sections.priorUnexecuted(), sections.forecastPolicyRef(), sections.debt(),
                sections.savingInvestment(), budget, combined, List.copyOf(calculations));
        var rules = options.stream().map(AnalysisFinancialInputs::rule).toList();
        return new Options(combined,merged,rules,funds,caps);
    }

    // 현재 합성 Seed의 명시된 변동생활비 전망 원천만 인정한다.
    // 고객의 자유 입력 이름이나 일반 일회성 지출을 변동 평균에 포함시키지 않는다.
    static Set<Long> verifiedVariableFlowIds(FinancialSnapshot data, LocalDate today, LocalDate next) {
        var ids = new java.util.HashSet<Long>();
        for (var f : data.plannedCashflows()) {
            if (!"EXPENSE".equals(f.sourceKind()) || !"MOCK".equals(f.sourceType())
                    || !"OUT".equals(f.direction()) || !"SCHEDULED".equals(f.status())
                    || !"ESTIMATED".equals(f.certainty()) || f.expenseScheduleId()==null
                    || f.expectedProcessingDate()==null || f.expectedProcessingDate().isBefore(today)
                    || !f.expectedProcessingDate().isBefore(next) || f.amount()==null || f.amount()<=0
                    || f.paymentAccountId()==null || f.matchedTransactionId()!=null || f.processedAt()!=null
                    || f.autoTransferId()!=null || f.loanScheduleId()!=null || f.cardBillId()!=null
                    || f.savingsContractId()!=null) continue;
            var sources = data.expenseSchedules().stream().filter(e -> Objects.equals(e.id(),f.expenseScheduleId())).toList();
            if (sources.size()!=1) continue;
            var e = sources.getFirst();
            if ("MOCK".equals(e.sourceType()) && "변동 생활비 예상".equals(e.name())
                    && "ONE_TIME".equals(e.scheduleType()) && "ESTIMATED".equals(e.confirmationStatus())
                    && Boolean.TRUE.equals(e.active()) && "LIVING".equals(e.purpose())
                    && "BANK".equals(e.paymentMethod()) && e.paymentCardId()==null && e.originCashflowId()==null
                    && Objects.equals(e.paymentAccountId(),f.paymentAccountId())
                    && Objects.equals(e.expenseDate(),f.scheduledDate()) && Objects.equals(e.amount(),f.amount()))
                ids.add(f.id());
        }
        return Set.copyOf(ids);
    }

    // 검증 서비스의 일정과 분석 스냅샷이 동일한 원천·회차·금액인지 대조한다.
    static Set<Long> verifiedSecuritiesFlowIds(FinancialSnapshot data,
            List<ScheduledSecuritiesTransfers.Schedule> scheduled, LocalDate next) {
        var result = new java.util.HashSet<Long>();
        for (var transfer : scheduled) {
            var flow = transfer.flow();
            LocalDate due = flow.getExpectedProcessingDate() == null ? flow.getScheduledDate() : flow.getExpectedProcessingDate();
            if (due == null) return null;
            if (!due.isBefore(next)) continue;
            var rows = data.plannedCashflows().stream().filter(f -> Objects.equals(f.id(), flow.getId())).toList();
            if (rows.size() != 1 || flow.getId() == null || !result.add(flow.getId())) return null;
            var row = rows.getFirst();
            if (!Objects.equals(row.paymentAccountId(), flow.getPaymentAccountId())
                    || !Objects.equals(row.autoTransferId(), flow.getAutoTransferId())
                    || !Objects.equals(row.amount(), flow.getAmount())
                    || !Objects.equals(row.scheduledDate(), flow.getScheduledDate())
                    || !Objects.equals(row.expectedProcessingDate(), flow.getExpectedProcessingDate())) return null;
        }
        return Set.copyOf(result);
    }

    static List<Map<String,Object>> recurringInvestmentOptions(FinancialSnapshot data,
            List<ScheduledSecuritiesTransfers.Schedule> scheduled, V5References refs,
            LocalDate today, LocalDate next, long salaryAccountId) {
        var options = new ArrayList<Map<String,Object>>();
        var occurrences = new java.util.HashSet<List<Object>>();
        for (var transfer : scheduled) {
            var flow = transfer.flow();
            LocalDate processing = flow.getExpectedProcessingDate();
            LocalDate due = processing == null ? flow.getScheduledDate() : processing;
            if (!due.isBefore(next)) continue;
            if (due.isBefore(today) || processing == null || flow.getCertainty() != Certainty.CONFIRMED
                    || !Objects.equals(flow.getPaymentAccountId(), salaryAccountId)
                    || !occurrences.add(List.of(flow.getAutoTransferId(), flow.getScheduledDate()))
                    || data.transactionMatches().stream().anyMatch(m -> Objects.equals(m.plannedCashflowId(), flow.getId())
                            && !"REJECTED".equals(m.matchStatus()))
                    || data.fundReservations().stream().anyMatch(r -> Objects.equals(r.plannedCashflowId(), flow.getId())
                            && !"RELEASED".equals(r.status()))) return null;
            String flowRef = refs.ref("flow", flow.getId());
            int day = refs.day(due);
            long amount = flow.getAmount();
            var option = option("SECURITIES_DEPOSIT", refs.ref("bank", flow.getPaymentAccountId()), amount, amount,
                    refs.evidence(flowRef, "MOCK_BANK", day, "confirmed", "증권계좌 정기이체 예정"));
            option.put("option_id", AnalysisCandidateVerifier.SCHEDULED_SECURITIES_PREFIX + flowRef);
            option.put("target_ref", refs.ref("securities", transfer.securitiesAccountId()));
            option.put("execution_day", day);
            option.put("deadline_day", day);
            option.put("execution_total_krw", amount);
            option.put("conditions", List.of("기관의 기존 정기이체에 배정하는 금액입니다. 별도 입금이나 매수를 실행하지 않습니다."));
            options.add(option);
        }
        return options;
    }

    static LocalDate nextPayday(LocalDate today, LocalDate credited, FinancialSnapshot.PaydaySettingRow setting) {
        return PayrollCalendar.nextPayday(today, credited, setting.paydayDayOfMonth(), setting.paydayShiftRule()).orElse(null);
    }

    static List<Map<String,Object>> requiredOptions(Map<String,Object> facts, LivingCashflowCalculator.Scenario baseline,
                                                            String livingAccount, int nextDay) {
        var result = new ArrayList<Map<String,Object>>();
        long living = baseline.newLivingNeedKrw();
        long total = living;
        if (living > 0) result.add(hold("LIVING_RESERVE", livingAccount, living, living, baseline.evidenceIds()));
        for (var o : rows(facts.get("obligations"))) {
            // 나머지 생활비/카드 출금은 생활비 전망에 이미 반영된다.
            if ("OTHER".equals(o.get("kind"))) return null;
            if (!"LOAN".equals(o.get("kind"))) continue;
            if (o.get("due_day") == null || o.get("new_required_krw") == null
                    || o.get("existing_funded_krw") == null || o.get("account_ref") == null
                    || o.get("target_ref") == null || o.get("obligation_ref") == null
                    || !Set.of("confirmed","estimated").contains(Objects.toString(o.get("certainty"),""))) return null;
            long day = amount(o.get("due_day"));
            // 이미 지난 납부일을 오늘 자동처리 예정으로 위장하지 않는다.
            if (day < 0) return null;
            if (day >= nextDay) continue;
            long fresh = amount(o.get("new_required_krw"));
            long existing = amount(o.get("existing_funded_krw"));
            if (fresh == 0 && existing == 0) continue;
            var funds = rows(facts.get("existing_funds")).stream()
                    .filter(f -> Objects.equals(o.get("obligation_ref"), f.get("obligation_ref"))
                            && Objects.equals(o.get("account_ref"), f.get("account_ref"))
                            && "confirmed".equals(f.get("certainty")) && f.get("remaining_krw") != null)
                    .map(f -> row("earmark_ref", f.get("earmark_ref"), "amount_krw", f.get("remaining_krw"))).toList();
            if (funds.stream().mapToLong(f -> amount(f.get("amount_krw"))).sum() != existing) return null;
            var option = option("REQUIRED_PAYMENT", (String) o.get("account_ref"), fresh, fresh, strings(o.get("evidence_ids")));
            boolean estimated = "estimated".equals(o.get("certainty"));
            option.put("option_id", (estimated ? SCHEDULED_DEBT_ESTIMATED_PREFIX : SCHEDULED_DEBT_PREFIX)
                    + o.get("obligation_ref"));
            option.put("certainty", o.get("certainty"));
            option.put("conditions", List.of("기존 약정 납부를 위한 금액 확보입니다. 별도 추가 상환을 실행하지 않습니다.",
                    "실제 납부 처리일과 금액은 실행 전에 재확인합니다."));
            option.put("target_ref", o.get("target_ref"));
            option.put("obligation_ref", o.get("obligation_ref"));
            option.put("existing_funding", funds);
            option.put("execution_day", day);
            option.put("deadline_day", day);
            option.put("execution_total_krw", Math.addExact(fresh, existing));
            result.add(option);
            total = Math.addExact(total, fresh);
        }
        return total == baseline.mandatoryNeedKrw() ? result : null;
    }

    private static Map<String,Object> hold(String purpose, String account, long max, long min, List<String> evidence) {
        return option(purpose, account, max, min, evidence);
    }

    static Map<String,Object> option(String purpose, String account, long max, long min, List<String> evidence) {
        return row("option_id", "opt-" + purpose, "alternative_group", null, "scenario_id", null, "purpose", purpose,
                "target_ref", null, "account_ref", account, "obligation_ref", null, "new_allocation_krw", max,
                "existing_funding", List.of(), "execution_total_krw", null, "execution_day", null, "available_from_day", 0,
                "deadline_day", null, "quote_ref", null, "conditions", List.of(), "effects", List.of(),
                "calculation_refs", List.of("cashflow-" + UUID.randomUUID()), "evidence_ids", evidence, "certainty", "confirmed",
                "validation_status", "VALID", "amount_range", max == 0 ? null : row("min_krw", min, "max_krw", max, "step_krw", 1));
    }

    /**
     * 계획에 포함할 수 있는 정확한 선계산 금액만 허용한다. 거래 실행 승인과는 무관하다.
     * 최소 납입액을 확인하지 못하는 조건부 추가 적금은 별도 검산 전까지 제외한다.
     */
    static Map<String,Object> admissibleOptional(Map<String,Object> option, List<Map<String,Object>> calculations,
            Map<String,Object> context, Map<String,Long> caps, long remaining, int nextDay) {
        String purpose = Objects.toString(option.get("purpose"), "");
        String status = Objects.toString(option.get("validation_status"), "");
        if (!Set.of("EXTRA_REPAYMENT","SAVING_DEPOSIT","SECURITIES_DEPOSIT").contains(purpose)
                || !Set.of("VALID","CONDITIONAL").contains(status)
                || "CONDITIONAL".equals(status) && "SAVING_DEPOSIT".equals(purpose)
                || option.get("amount_range") == null || option.get("new_allocation_krw") == null
                || option.get("execution_total_krw") == null || option.get("execution_day") == null
                || option.get("account_ref") == null || option.get("target_ref") == null
                || option.get("obligation_ref") != null || !List.of().equals(option.get("existing_funding"))
                || option.get("option_id") == null || option.get("alternative_group") == null) return null;
        long selected = amount(option.get("new_allocation_krw"));
        long day = amount(option.get("execution_day"));
        Long cap = caps.get(option.get("account_ref"));
        var range = object(option.get("amount_range"));
        long min = amount(range.get("min_krw")), max = amount(range.get("max_krw")), step = amount(range.get("step_krw"));
        if (cap == null || selected <= 0 || selected > remaining || selected > cap
                || selected != amount(option.get("execution_total_krw")) || day < 0 || day >= nextDay
                || min <= 0 || step <= 0 || selected < min || selected > max || (selected-min)%step != 0
                || option.get("available_from_day") == null || day < amount(option.get("available_from_day"))
                || option.get("deadline_day") != null && day > amount(option.get("deadline_day"))
                || "EXTRA_REPAYMENT".equals(purpose) && (option.get("quote_ref") == null || min != max)
                || !"EXTRA_REPAYMENT".equals(purpose) && option.get("quote_ref") != null) return null;
        var ids = strings(option.get("calculation_refs"));
        if (ids.size()!=1 || strings(option.get("evidence_ids")).isEmpty()) return null;
        var matches = calculations.stream().filter(c -> ids.getFirst().equals(c.get("calculation_id"))).toList();
        if (matches.size()!=1) return null;
        var calculation = matches.getFirst();
        if (!List.of().equals(calculation.get("blockers")) || calculation.get("option")==null
                || calculation.get("amount_krw")==null || amount(calculation.get("amount_krw"))!=selected
                || !("CONDITIONAL".equals(status) ? "CONDITIONAL" : "VERIFIED").equals(calculation.get("status"))) return null;
        var calculationContext=object(calculation.get("context"));
        if (!Objects.equals(context.get("run_id"),calculationContext.get("run_id"))
                || !Objects.equals(context.get("snapshot_id"),calculationContext.get("snapshot_id"))
                || amount(context.get("data_version"))!=amount(calculationContext.get("data_version"))
                || amount(context.get("revision"))!=amount(calculationContext.get("revision"))) return null;
        var raw=object(calculation.get("option"));
        for (String key:List.of("option_id","alternative_group","purpose","account_ref","target_ref","obligation_ref",
                "quote_ref","certainty","validation_status","conditions","calculation_refs"))
            if (!Objects.equals(raw.get(key),option.get(key))) return null;
        for (String key:List.of("new_allocation_krw","execution_total_krw","execution_day","available_from_day","deadline_day")) {
            Object left=raw.get(key), right=option.get(key);
            if (left==null || right==null ? left!=right : amount(left)!=amount(right)) return null;
        }
        if (!List.of().equals(raw.get("existing_funding"))
                || !Objects.equals(raw.get("evidence_refs"),option.get("evidence_ids"))
                || !strings(calculation.get("evidence_refs")).containsAll(strings(option.get("evidence_ids")))) return null;
        if ("CONDITIONAL".equals(status) && (!"conditional".equals(option.get("certainty"))
                || strings(option.get("conditions")).isEmpty())) return null;
        // 기존 계산에서 승인한 금액만 선택 가능. 새로운 금액은 CALC 재계산 이후에만 허용한다.
        return exactOption(option);
    }

    private static Map<String,Object> exactOption(Map<String,Object> option) {
        long amount = amount(option.get("new_allocation_krw"));
        var copy = new LinkedHashMap<>(option);
        copy.put("amount_range", row("min_krw", amount, "max_krw", amount, "step_krw", 1));
        return copy;
    }

    static Rule rule(Map<String,Object> option) {
        boolean required = Set.of("LIVING_RESERVE", "REQUIRED_PAYMENT").contains(option.get("purpose"))
                || isScheduledSecurities(option) || isScheduledSaving(option);
        if (option.get("amount_range") == null) return new Rule(null, option, required);
        var range = object(option.get("amount_range"));
        var limits = new AllowedOptionRange((String) option.get("option_id"), (String) option.get("alternative_group"),
                (String) option.get("purpose"), (String) option.get("account_ref"), (String) option.get("target_ref"),
                (String) option.get("obligation_ref"), amount(range.get("min_krw")), amount(range.get("max_krw")),
                amount(range.get("step_krw")), option.get("execution_day") == null ? null : amount(option.get("execution_day")),
                Set.copyOf(strings(option.get("evidence_ids"))));
        return new Rule(limits, option, required);
    }
}
