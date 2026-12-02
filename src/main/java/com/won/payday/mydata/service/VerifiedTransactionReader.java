package com.won.payday.mydata.service;

import com.won.payday.account.repository.CardBillRepository;
import com.won.payday.account.repository.CardUsageRepository;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.repository.TransactionMatchRepository;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.transaction.service.TransactionSnapshotClassifier;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** #17/#21에서 재사용할 내부 전용 검증 거래 조회. DB 원천·분류를 변경하지 않는다. */
@Service
@RequiredArgsConstructor
public class VerifiedTransactionReader {
    private final MockMydataService mydata;
    private final BankTransactionRepository bank;
    private final CardUsageRepository card;
    private final CardBillRepository bills;
    private final TransactionMatchRepository matches;
    private final TransactionSnapshotClassifier classifier;

    public record Batch(long owner, String syncId, OffsetDateTime sourceAsOf, List<Decision> decisions) {
        public Batch { decisions=List.copyOf(decisions); }
        @Override public String toString() { return "VerifiedTransactionBatch[redacted]"; }
    }

    @Transactional
    public Batch read(long owner) {
        // 같은 트랜잭션에서 고객 잠금·현재 유효 동의·15개 완료 범위를 확인한다.
        var verified=mydata.requireVerifiedSync(owner);
        var banks=bank.findAllOwnedByUserId(owner);
        var cards=card.findAllOwnedByUserId(owner);
        var billRows=bills.findAllOwnedByUserId(owner);
        var links=matches.findAllOwnedByUserId(owner);
        Set<Long> bankSources=Set.copyOf(verified.proofs().get(Scope.BANK_TRANSACTION.key).evidenceIds());
        Set<Long> cardSources=Set.copyOf(verified.proofs().get(Scope.CARD_TRANSACTION.key).evidenceIds());
        Set<Long> billSources=Set.copyOf(verified.proofs().get(Scope.CARD_BILL.key).evidenceIds());
        if(banks.stream().anyMatch(t->!bankSources.contains(t.getSyncId()))
                || cards.stream().anyMatch(t->!cardSources.contains(t.getSyncId()))
                || billRows.stream().anyMatch(t->!billSources.contains(t.getSyncId()))) throw conflict();
        Set<Long> bankIds=banks.stream().map(t->t.getId()).collect(Collectors.toSet());
        Set<Long> cardIds=cards.stream().map(t->t.getId()).collect(Collectors.toSet());
        Set<Long> billIds=billRows.stream().map(t->t.getId()).collect(Collectors.toSet());
        // #4에서 실제로 사용하는 링크의 양쪽 원천이 같은 고객의 검증 목록에 속해야 한다.
        for(var link:links) {
            if(!bankIds.contains(link.getBankTransactionId())) throw conflict();
            boolean owned=switch(link.getMatchType()) {
                case INTERNAL_TRANSFER -> bankIds.contains(link.getOtherBankTransactionId());
                case CARD_SETTLEMENT -> billIds.contains(link.getCardBillId());
                case DEBIT_CARD -> cardIds.contains(link.getCardUsageId());
                default -> true;
            };
            if(!owned) throw conflict();
        }
        var decisions=classifier.classifyOwnedSnapshot(banks,cards,billRows,links);
        // 작업 중 원천/동의/조회 그룹이 달라지면 예전 검증 결과를 사용하지 않는다.
        if(!verified.equals(mydata.requireVerifiedSync(owner))) throw conflict();
        return new Batch(owner,verified.syncId(),verified.sourceAsOf(),decisions);
    }

    private static BusinessException conflict() { return new BusinessException(ErrorCode.SYNC_CONFLICT); }
}
