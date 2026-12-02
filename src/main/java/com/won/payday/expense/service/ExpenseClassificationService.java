package com.won.payday.expense.service;

import com.won.payday.account.domain.CardUsage;
import com.won.payday.account.repository.CardUsageRepository;
import com.won.payday.expense.dto.ExpenseDtos.Category;
import com.won.payday.expense.dto.ExpenseDtos.Classification;
import com.won.payday.expense.dto.ExpenseDtos.Unclear;
import com.won.payday.global.domain.FinanceEnums.CardUsageStatus;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.global.domain.FinanceEnums.TransactionMatchStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.service.SetupMutationService;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.domain.TransactionMatch;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.repository.TransactionMatchRepository;
import com.won.payday.transaction.service.TransactionClassificationPolicy;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Row;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ExpenseClassificationService {
    private final VerifiedTransactionReader verified;
    private final MockMydataService mydata;
    private final BankTransactionRepository bank;
    private final CardUsageRepository card;
    private final TransactionMatchRepository matches;
    private final TransactionClassificationPolicy policy;
    private final SetupMutationService mutation;

    @Transactional
    public List<Unclear> unclear(long owner) {
        var batch=verified.read(owner);
        var links=matches.findAllOwnedByUserId(owner);
        var candidates=batch.decisions().stream().filter(d->d.status()==ClassificationStatus.NEEDS_CONFIRMATION)
            .map(d->d.ref()).collect(java.util.stream.Collectors.toSet());
        var rows=new ArrayList<Unclear>();
        for(var t:bank.findAllOwnedByUserId(owner)) {
            Row row=bankRow(t);
            if(candidates.contains(row.ref()) && confirmable(row,links) && t.getExpenseScheduleId()==null)
                rows.add(new Unclear(ref(owner,row.ref()),t.getTransDate(),t.getMemoMasked()==null||t.getMemoMasked().isBlank()?"용도 확인 필요":t.getMemoMasked(),t.getAmount()));
        }
        for(var t:card.findAllOwnedByUserId(owner)) {
            Row row=cardRow(t);
            if(candidates.contains(row.ref()) && confirmable(row,links))
                rows.add(new Unclear(ref(owner,row.ref()),t.getApprovalDate(),"카드 이용내역",t.getAmount()));
        }
        requireSameSync(owner,batch);
        return List.copyOf(rows);
    }

    @Transactional
    public Classification classify(long owner,String transactionRef,Category answer) {
        if(answer==null || transactionRef==null || transactionRef.isBlank()) throw new BusinessException(ErrorCode.INVALID_INPUT);
        var batch=verified.read(owner);
        var links=matches.findAllOwnedByUserId(owner);
        TransactionCategory target=answer==Category.FIXED_SAVING_INVESTMENT?TransactionCategory.FIXED_SAVING:TransactionCategory.valueOf(answer.name());
        for(var t:bank.findAllOwnedByUserId(owner)) {
            Row row=bankRow(t);
            if(!ref(owner,row.ref()).equals(transactionRef)) continue;
            requireCandidate(batch,row,links,target,t.getExpenseScheduleId()!=null);
            var result=policy.confirm(row,target);
            if(result.invalidateFactPack()) {
                t.setCategory(result.updated().category());
                t.setClassificationStatus(result.updated().classificationStatus());
                t.setConsumptionIncluded(result.updated().sourceConsumption());
                bank.saveAndFlush(t);
                mutation.invalidateAnalysis(owner);
            }
            requireSameSync(owner,batch);
            return new Classification(transactionRef,answer);
        }
        for(var t:card.findAllOwnedByUserId(owner)) {
            Row row=cardRow(t);
            if(!ref(owner,row.ref()).equals(transactionRef)) continue;
            requireCandidate(batch,row,links,target,false);
            var result=policy.confirm(row,target);
            if(result.invalidateFactPack()) {
                t.setCategory(result.updated().category());
                t.setClassificationStatus(result.updated().classificationStatus());
                t.setConsumptionIncluded(result.updated().sourceConsumption());
                card.saveAndFlush(t);
                mutation.invalidateAnalysis(owner);
            }
            requireSameSync(owner,batch);
            return new Classification(transactionRef,answer);
        }
        throw new BusinessException(ErrorCode.NOT_FOUND);
    }

    private void requireSameSync(long owner,VerifiedTransactionReader.Batch batch) {
        var current=mydata.requireVerifiedSync(owner);
        if(!batch.syncId().equals(current.syncId()) || !batch.sourceAsOf().equals(current.sourceAsOf()))
            throw new BusinessException(ErrorCode.SYNC_CONFLICT);
    }

    private static void requireCandidate(VerifiedTransactionReader.Batch batch,Row row,List<TransactionMatch> links,TransactionCategory target,boolean scheduleLinked) {
        if(!confirmable(row,links) || scheduleLinked) throw new BusinessException(ErrorCode.CLASSIFICATION_CONFLICT);
        var d=batch.decisions().stream().filter(x->x.ref().equals(row.ref())).findFirst()
            .orElseThrow(()->new BusinessException(ErrorCode.CLASSIFICATION_CONFLICT));
        if(row.classificationStatus()==ClassificationStatus.CONFIRMED && row.category()!=target)
            throw new BusinessException(ErrorCode.CLASSIFICATION_CONFLICT);
        if(d.status()!=ClassificationStatus.NEEDS_CONFIRMATION && row.category()!=target
            && row.classificationStatus()!=ClassificationStatus.UNKNOWN) throw new BusinessException(ErrorCode.CLASSIFICATION_CONFLICT);
    }
    private static boolean confirmable(Row row,List<TransactionMatch> links) {
        if(row.direction()!=TransactionDirection.OUT || row.dedupStatus()!=DedupStatus.CONFIRMED || row.reversalOfId()!=null
            || "06".equals(row.rawType()) || "07".equals(row.rawType())
            || row.category()==TransactionCategory.SALARY || row.category()==TransactionCategory.OTHER_INCOME
            || row.ref().source()==Source.CARD && row.cardStatus()!=CardUsageStatus.APPROVED) return false;
        return links.stream().noneMatch(m->m.getMatchStatus()!=TransactionMatchStatus.REJECTED &&
            (row.ref().source()==Source.BANK && (Objects.equals(m.getBankTransactionId(),row.ref().id())
                || Objects.equals(m.getOtherBankTransactionId(),row.ref().id()))
             || row.ref().source()==Source.CARD && Objects.equals(m.getCardUsageId(),row.ref().id())));
    }
    private static Row bankRow(BankTransaction t) {
        return new Row(new Ref(Source.BANK,t.getId()),t.getAccountId(),t.getSourceRowKey(),t.getTransDate(),t.getAmount(),
            t.getDirection(),t.getCategory(),t.getClassificationStatus(),t.getDedupStatus(),t.getConsumptionIncluded(),
            t.getReversalOfId(),t.getRawTransType(),null);
    }
    private static Row cardRow(CardUsage t) {
        return new Row(new Ref(Source.CARD,t.getId()),t.getCardId(),t.getSourceRowKey(),t.getApprovalDate(),t.getAmount(),
            t.getReversalOfId()==null?TransactionDirection.OUT:TransactionDirection.IN,t.getCategory(),t.getClassificationStatus(),
            t.getDedupStatus(),t.getConsumptionIncluded(),t.getReversalOfId(),null,t.getStatus());
    }
    private static String ref(long owner,Ref ref) { return SetupReferences.ref(owner,ref.source()==Source.BANK?"bank-txn":"card-txn",ref.id()); }
}
