package com.won.payday.expense.service;

import static com.won.payday.mydata.service.MockMydataPolicy.Scope.BANK_AUTO_TRANSFER;
import static com.won.payday.mydata.service.MockMydataPolicy.Scope.SEC_ACCOUNT;

import com.won.payday.account.repository.SecuritiesAccountRepository;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.global.domain.FinanceEnums.AutoTransferRuleStatus;
import com.won.payday.global.domain.FinanceEnums.AutoTransferStatus;
import com.won.payday.global.domain.FinanceEnums.CashflowSourceKind;
import com.won.payday.global.domain.FinanceEnums.PlannedCashflowDirection;
import com.won.payday.global.domain.FinanceEnums.PlannedCashflowStatus;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.transaction.repository.AutoTransferRepository;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ScheduledSecuritiesTransfers {
    private final AutoTransferRepository transfers;
    private final SecuritiesAccountRepository accounts;

    public record Schedule(PlannedCashflow flow, long securitiesAccountId) {}

    // 기관·계좌 키를 함께 대조한다. 메모·금액·연결 은행만으로 증권계좌를 추정하지 않는다.
    public List<Schedule> read(long owner, VerifiedSync verified, List<PlannedCashflow> flows) {
        if (owner != verified.owner()) throw new IllegalArgumentException("금융 조회 소유권 불일치");
        var transferProof = verified.proofs().get(BANK_AUTO_TRANSFER.key);
        var securitiesProof = verified.proofs().get(SEC_ACCOUNT.key);
        if (transferProof == null || securitiesProof == null) return List.of();
        var rules = transfers.findAllOwnedByUserId(owner);
        var targets = accounts.findAllOwnedByUserId(owner);
        var result = new java.util.ArrayList<Schedule>();
        for (var f : flows) {
            if (!pendingTransfer(f) || !Objects.equals(f.getUserId(), owner)) continue;
            var rulesForFlow = rules.stream().filter(t -> Objects.equals(t.getId(), f.getAutoTransferId())
                    && transferProof.evidenceIds().contains(t.getSyncId())
                    && t.getStatus() == AutoTransferStatus.ACTIVE && t.getRuleStatus() != AutoTransferRuleStatus.UNKNOWN
                    && Objects.equals(t.getSourceAccountId(), f.getPaymentAccountId())
                    && Objects.equals(t.getAmount(), f.getAmount()) && t.getScheduledOrgCode() != null
                    && t.getDestinationAccountKey() != null
                    && (t.getStartDate() == null || !f.getScheduledDate().isBefore(t.getStartDate()))
                    && (t.getEndDate() == null || !f.getScheduledDate().isAfter(t.getEndDate()))).toList();
            if (rulesForFlow.size() != 1) continue;
            var rule = rulesForFlow.getFirst();
            var matches = targets.stream().filter(a -> a.getSyncId() != null && securitiesProof.evidenceIds().contains(a.getSyncId())
                    && "KRW".equals(a.getCurrencyCode())
                    && rule.getScheduledOrgCode().equals(a.getInstitutionCode())
                    && rule.getDestinationAccountKey().equals(a.getSourceAccountKey())).toList();
            if (matches.size() == 1) result.add(new Schedule(f, matches.getFirst().getId()));
        }
        return List.copyOf(result);
    }

    private static boolean pendingTransfer(PlannedCashflow f) {
        return f.getSourceKind() == CashflowSourceKind.AUTO_TRANSFER && f.getAutoTransferId() != null
                && f.getExpenseScheduleId() == null && f.getSavingsContractId() == null
                && f.getDirection() == PlannedCashflowDirection.OUT && f.getStatus() == PlannedCashflowStatus.SCHEDULED
                && f.getPaymentAccountId() != null && f.getScheduledDate() != null && f.getAmount() != null
                && f.getAmount() > 0 && f.getMatchedTransactionId() == null && f.getProcessedAt() == null;
    }
}
