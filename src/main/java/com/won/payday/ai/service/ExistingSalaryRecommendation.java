package com.won.payday.ai.service;

import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.expense.service.ScheduledSecuritiesTransfers;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.member.service.OnboardingService;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.payday.dto.SalaryDtos.Recommendation;
import com.won.payday.payday.dto.SalaryDtos.RecommendationStatus;
import com.won.payday.payday.service.SalaryRecommendation;
import com.won.payday.payday.service.SalaryPrincipalService;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.won.payday.ai.service.V5ReservationProjection.row;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.amount;

/** 신규·기존 급여 공통, 분석 실행/세션/LLM 및 쓰기 없는 보수적 진단. */
@Service
@RequiredArgsConstructor
public class ExistingSalaryRecommendation implements SalaryRecommendation {
    private final OnboardingService onboarding;
    private final MockMydataService mydata;
    private final VerifiedTransactionReader verified;
    private final FinancialDataQueryService query;
    private final V5RequestAssembler assembler;
    private final V5CashflowProjection cashflow;
    private final V5DebtProjection debts;
    private final PlannedCashflowRepository planned;
    private final ScheduledSecuritiesTransfers securities;

    // 호출자가 소유권/원금 검증 때 확보한 고객 잠금을 유지한다. FOR UPDATE 때문에 readOnly 전환 금지.
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Recommendation evaluate(long owner, long depositId, long cap, OffsetDateTime creditedAt) {
        if (!WonAmount.isValid(cap)) return unknown();
        if (!SalaryPrincipalService.hasMinimumPrincipal(cap))
            return Recommendation.unavailable(RecommendationStatus.BELOW_THRESHOLD);
        if (!onboarding.entry(owner).completed()) return unknown();
        var proof = mydata.findVerifiedSync(owner).orElse(null);
        if (proof == null || proof.owner() != owner || proof.sourceAsOf() == null) return unknown();
        var batch = verified.read(owner);
        if (batch.owner() != owner || !Objects.equals(batch.syncId(), proof.syncId())
                || batch.sourceAsOf() == null || !batch.sourceAsOf().isEqual(proof.sourceAsOf())) return unknown();
        var data = query.readVerified(proof);
        var scope = new V5RequestAssembler.Scope(owner, UUID.randomUUID(), 1L, proof.sourceAsOf());
        var refs = new V5References(owner, scope.runId(), scope.dataVersion(), scope.asOf());
        assembler.registerSources(scope, data, refs);
        var salary = data.bankTransactions().stream().filter(t -> Objects.equals(t.id(), depositId))
                .findFirst().orElse(null);
        if (salary == null || !V5ReservationProjection.isSalary(salary)) return unknown();
        var settings = data.paydaySettings().stream().filter(s -> Objects.equals(s.salaryAccountId(), salary.accountId())).toList();
        if (settings.size() != 1 || settings.getFirst().livingAccountId() == null) return unknown();
        var setting = settings.getFirst();
        var today = scope.asOf().atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate();
        var next = AnalysisFinancialInputs.nextPayday(today, salary.transDate(), setting);
        if (next == null || !next.isAfter(today)) return unknown();
        var scheduled = securities.read(owner, proof, planned.findAllOwnedByUserId(owner));
        var recurring = AnalysisFinancialInputs.recurringInvestmentOptions(data, scheduled, refs, today, next, salary.accountId());
        var verifiedSecurities = AnalysisFinancialInputs.verifiedSecuritiesFlowIds(data, scheduled, next);
        if (recurring == null || verifiedSecurities == null) return unknown();
        var inputs = new V5CashflowProjection.VerifiedInputs(next, today, batch.decisions(), Map.of(),
                AnalysisFinancialInputs.verifiedVariableFlowIds(data, today, next), Set.of(),
                true, true, Optional.empty(), verifiedSecurities);
        var living = cashflow.project(scope, data, depositId, cap, refs, inputs);
        var baseline = living.calculation().baseline();
        if (living.calculation().unresolved() || baseline.mandatoryNeedKrw() == null) return unknown();
        var saving = V5SavingInvestmentAnalysis.mandatorySavings(data, refs, living, today, next, salary.accountId());
        if (saving == null) return unknown();
        var observedAt = query.observationTime();
        if (observedAt == null || observedAt.isBefore(scope.asOf())) return unknown();
        var debt = debts.projectMandatory(scope, data, refs, next, living, observedAt);
        if (!Objects.equals(debt.mandatoryNewKrw(),
                Math.subtractExact(baseline.mandatoryNeedKrw(), baseline.newLivingNeedKrw()))) return unknown();
        var obligations = V5DebtAnalysis.mergeObligations(living.obligations(), debt.obligations());
        if (AnalysisFinancialInputs.requiredOptions(row("obligations", obligations, "existing_funds", living.existingFunds()),
                baseline, refs.ref("bank", setting.livingAccountId()), refs.day(next)) == null) return unknown();
        long mandatory = baseline.mandatoryNeedKrw();
        for (var transfer : recurring) mandatory = Math.addExact(mandatory, amount(transfer.get("new_allocation_krw")));
        for (var transfer : saving) mandatory = Math.addExact(mandatory, amount(transfer.get("new_allocation_krw")));
        if (!mydata.findVerifiedSync(owner).filter(proof::equals).isPresent()) return unknown();
        return classify(cap, mandatory);
    }

    static Recommendation classify(long cap, Long mandatory) {
        if (!WonAmount.isValid(cap) || !WonAmount.isValid(mandatory)) return unknown();
        long surplus = Math.max(0L, cap - mandatory);
        var status = !SalaryPrincipalService.hasMinimumPrincipal(cap) ? RecommendationStatus.BELOW_THRESHOLD
                : mandatory > cap ? RecommendationStatus.INSUFFICIENT : RecommendationStatus.RECOMMENDED;
        return new Recommendation(mandatory, surplus, status);
    }

    private static Recommendation unknown() {
        return Recommendation.unavailable(RecommendationStatus.UNCONFIRMED);
    }
}
