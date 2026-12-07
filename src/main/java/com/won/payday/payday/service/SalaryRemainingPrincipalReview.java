package com.won.payday.payday.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import com.won.payday.mydata.domain.FinanceSync;
import com.won.payday.mydata.repository.FinanceSyncRepository;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.payday.domain.PaydaySetting;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.repository.BankTransactionRepository;
import java.time.LocalDate;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** #152 검토 경로. 공개 API는 팀의 금융 정책/독립 검산 승인 전 기존 정책을 사용한다. */
@Component
@RequiredArgsConstructor
public class SalaryRemainingPrincipalReview {
    private final FinanceSyncRepository financeSyncs;
    private final BankTransactionRepository transactions;
    private final VerifiedTransactionReader verifiedTransactions;

    @Transactional(propagation = Propagation.MANDATORY)
    public SalaryRemainingCalculator.Result evaluate(long owner, BankAccount account, BankTransaction salary,
            PaydaySetting setting, VerifiedSync verified) {
        if (verified.owner() != owner || verified.sourceAsOf() == null
                || !Objects.equals(account.getUserId(), owner)
                || !Objects.equals(setting.getUserId(), owner)
                || !Objects.equals(setting.getSalaryAccountId(), account.getId())
                || !Objects.equals(salary.getAccountId(), account.getId())
                || !PayrollSettingsService.eligible(account, verified)) return null;
        var proof = verified.proofs().get(Scope.BANK_TRANSACTION.key);
        if (proof == null || !proof.complete()) return null;
        // 과거 적금 별도 조회 범위를 최근 급여 원장의 연속 조회 증명으로 사용하지 않는다.
        var matching = financeSyncs.findAllOwnedByUserId(owner).stream()
                .filter(r -> proof.evidenceIds().contains(r.getId()) && r.getScopeKey() != null
                        && r.getScopeKey().matches("P0[1-5]:MOCK_AGGREGATED"))
                .toList();
        if (matching.size() != 1) return null;
        var main = matching.getFirst();
        LocalDate today = verified.sourceAsOf().atZoneSameInstant(SalaryPrincipalService.KST).toLocalDate();
        if (!covers(main, owner, verified, salary.getTransDate(), today)) return null;
        var batch = verifiedTransactions.read(owner);
        if (batch.owner() != owner || !Objects.equals(batch.syncId(), verified.syncId())
                || batch.sourceAsOf() == null || !batch.sourceAsOf().isEqual(verified.sourceAsOf())) return null;

        // 기존 API-15 달력과 동일 기준. 다음 급여일 당일 이후에는 과거 회차의 신규 배분을 금지한다는 검토안.
        if (setting.getPaydayShiftRule() == null || salary.getTransDate() == null) return null;
        var next = PayrollCalendar.nextPayday(salary.getTransDate(), salary.getTransDate(),
                setting.getPaydayDayOfMonth(), setting.getPaydayShiftRule().name());
        if (next.isEmpty()) return null;
        return SalaryRemainingCalculator.calculate(account, salary, verified.sourceAsOf(), main.getId(),
                next.orElseThrow(), transactions.findAllOwnedByUserId(owner), batch.decisions());
    }

    private static boolean covers(FinanceSync row, long owner, VerifiedSync verified, LocalDate credited, LocalDate today) {
        return row.getId() != null && Objects.equals(row.getUserId(), owner)
                && SalaryPrincipalService.WOORI_BANK.equals(row.getInstitutionCode())
                && Scope.BANK_TRANSACTION.endpoint.equals(row.getEndpointCode())
                && Scope.BANK_TRANSACTION.sourceSystem().equals(row.getSourceSystem())
                && row.getLookupStatus() == LookupStatus.SUCCESS && Boolean.TRUE.equals(row.getAllPagesFetched())
                && row.getDataAsOf() != null && row.getDataAsOf().isEqual(verified.sourceAsOf())
                && credited != null && !credited.isAfter(today) && row.getRangeStart() != null
                && row.getRangeEnd() != null && !row.getRangeStart().isAfter(credited)
                && !row.getRangeEnd().isBefore(today);
    }
}
