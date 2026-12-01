package com.won.payday.transaction.service;

import com.won.payday.account.domain.CardBill;
import com.won.payday.account.domain.CardUsage;
import com.won.payday.global.domain.FinanceEnums.CardUsageStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.domain.TransactionMatch;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Bill;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Link;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Row;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** #16/#24가 소유권 및 동일 조회 버전을 확인한 원천만 받는다. DB나 분석 세션을 변경하지 않는다. */
@Component
@RequiredArgsConstructor
public class TransactionSnapshotClassifier {
    private final TransactionClassificationPolicy policy;

    public List<Decision> classifyOwnedSnapshot(List<BankTransaction> bank, List<CardUsage> card,
                                               List<CardBill> bills, List<TransactionMatch> matches) {
        List<Row> rows = new ArrayList<>();
        bank.forEach(t -> rows.add(new Row(new Ref(Source.BANK, t.getId()), t.getAccountId(),
            t.getSourceRowKey(), t.getTransDate(), t.getAmount(), t.getDirection(), t.getCategory(),
            t.getClassificationStatus(), t.getDedupStatus(), t.getConsumptionIncluded(),
            t.getReversalOfId(), t.getRawTransType(), null)));
        card.forEach(t -> {
            boolean reversal = t.getReversalOfId() != null;
            boolean missingDate = reversal && t.getCanceledDate() == null;
            rows.add(new Row(new Ref(Source.CARD, t.getId()), t.getCardId(), t.getSourceRowKey(),
                reversal && !missingDate ? t.getCanceledDate() : t.getApprovalDate(), t.getAmount(),
                reversal ? TransactionDirection.IN : TransactionDirection.OUT, t.getCategory(),
                t.getClassificationStatus(), t.getDedupStatus(), t.getConsumptionIncluded(),
                t.getReversalOfId(), null, missingDate ? CardUsageStatus.UNKNOWN : t.getStatus()));
        });
        List<Link> links = matches.stream().map(m -> {
            Long target = switch (m.getMatchType()) {
                case INTERNAL_TRANSFER -> m.getOtherBankTransactionId();
                case CARD_SETTLEMENT -> m.getCardBillId();
                case DEBIT_CARD -> m.getCardUsageId();
                default -> null;
            };
            return target == null ? null : new Link(m.getBankTransactionId(), target,
                m.getMatchType(), m.getMatchStatus(), m.getMatchedAmount());
        }).filter(Objects::nonNull).toList();
        return policy.classify(rows, links, bills.stream().map(b -> new Bill(b.getId(),
            b.getSettlementAccountId(), b.getPaidAmount())).toList());
    }
}
