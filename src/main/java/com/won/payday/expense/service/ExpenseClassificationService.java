package com.won.payday.expense.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.domain.CardUsage;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.account.repository.CardUsageRepository;
import com.won.payday.expense.dto.ExpenseDtos.Category;
import com.won.payday.expense.dto.ExpenseDtos.Classification;
import com.won.payday.expense.dto.ExpenseDtos.Unclear;
import com.won.payday.global.domain.FinanceEnums.CardUsageStatus;
import com.won.payday.global.domain.FinanceEnums.ClassificationSource;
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
import com.won.payday.transaction.classify.PatternRules;
import com.won.payday.transaction.domain.TransactionMatch;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.repository.TransactionMatchRepository;
import com.won.payday.transaction.service.TransactionClassificationPolicy;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Row;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ExpenseClassificationService implements TransactionClassification {
    private final VerifiedTransactionReader verified;
    private final MockMydataService mydata;
    private final BankTransactionRepository bank;
    private final BankAccountRepository accounts;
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
        var bankRows=bank.findAllOwnedByUserId(owner);
        var owned=accounts.findAllOwnedByUserId(owner);
        for(var t:bankRows) {
            Row row=bankRow(t);
            // 월급 외 입금(기타 수입)은 예산에 쓰이지 않으므로 질문으로 막지 않는다. PUT으로는 여전히 답할 수 있다.
            boolean otherIncome=row.direction()==TransactionDirection.IN && row.category()!=TransactionCategory.SALARY;
            if(candidates.contains(row.ref()) && !otherIncome && confirmable(row,links) && t.getExpenseScheduleId()==null) {
                boolean income=row.direction()==TransactionDirection.IN;
                Integer day=income?null:recurringDay(t,bankRows);
                Category guess=suggested(row);
                rows.add(new Unclear(ref(owner,row.ref()),t.getTransDate(),t.getMemoMasked()==null||t.getMemoMasked().isBlank()?"용도 확인 필요":t.getMemoMasked(),
                    t.getAmount(),accountRef(owned,t.getAccountId()),day,
                    withSuggested(income?INCOME_CHOICES:day==null?ONE_OFF_CHOICES:RECURRING_CHOICES,guess),guess));
            }
        }
        for(var t:card.findAllOwnedByUserId(owner)) {
            Row row=cardRow(t);
            if(candidates.contains(row.ref()) && confirmable(row,links)) {
                Category guess=suggested(row);
                rows.add(new Unclear(ref(owner,row.ref()),t.getApprovalDate(),"카드 이용내역",t.getAmount(),null,null,withSuggested(CARD_CHOICES,guess),guess));
            }
        }
        requireSameSync(owner,batch);
        return List.copyOf(rows);
    }

    // 화면에 먼저 보여줄 선택지. '잘 모르겠어요'(UNKNOWN)는 화면이 항상 덧붙이며 API-10은 전체 분류를 허용한다.
    private static final List<Category> RECURRING_CHOICES=List.of(Category.FIXED_LIVING,Category.FIXED_SAVING_INVESTMENT,
        Category.FIXED_DEBT,Category.TRANSFER_DUPLICATE);
    private static final List<Category> ONE_OFF_CHOICES=List.of(Category.VARIABLE_INCLUDED,Category.VARIABLE_EXCLUDED,
        Category.TRANSFER_DUPLICATE);
    private static final List<Category> INCOME_CHOICES=List.of(Category.SALARY,Category.OTHER_INCOME);
    private static final List<Category> CARD_CHOICES=List.of(Category.VARIABLE_INCLUDED,Category.VARIABLE_EXCLUDED,
        Category.FIXED_LIVING);

    // 추정값이 있으면 선택지에 항상 넣는다. 반복 여부로 고른 목록에 없으면 맨 앞에 두고 나머지 순서는 그대로 둔다.
    static List<Category> withSuggested(List<Category> choices,Category suggested) {
        if(suggested==null || choices.contains(suggested)) return choices;
        var merged=new ArrayList<Category>(choices.size()+1);
        merged.add(suggested);
        merged.addAll(choices);
        return merged;
    }

    /**
     * 같은 통장에서 같은 상대(없으면 마스킹 메모)에게 같은 금액이 두 달 이상 나갔으면 반복 출금으로 본다.
     * 가장 자주 나온 날짜를 반복일로 쓰고, 횟수가 같으면 최근 날짜를 쓴다. 판단 근거가 없으면 null.
     */
    static Integer recurringDay(BankTransaction target,List<BankTransaction> all) {
        String key=PatternRules.recurrenceKey(target.getCounterpartyToken(),target.getMemoMasked());
        if(key==null || target.getAmount()==null) return null;
        var same=all.stream().filter(t->t.getDirection()==TransactionDirection.OUT && t.getDedupStatus()==DedupStatus.CONFIRMED
            && t.getReversalOfId()==null && t.getTransDate()!=null && Objects.equals(t.getAccountId(),target.getAccountId())
            && Objects.equals(t.getAmount(),target.getAmount()) && key.equals(PatternRules.recurrenceKey(t.getCounterpartyToken(),t.getMemoMasked()))).toList();
        if(same.stream().map(t->YearMonth.from(t.getTransDate())).distinct().count()<2) return null;
        Map<Integer,Long> counts=new HashMap<>();
        same.forEach(t->counts.merge(t.getTransDate().getDayOfMonth(),1L,Long::sum));
        return same.stream().max(Comparator.<BankTransaction>comparingLong(t->counts.get(t.getTransDate().getDayOfMonth()))
            .thenComparing(BankTransaction::getTransDate)).map(t->t.getTransDate().getDayOfMonth()).orElse(null);
    }
    // 분류기가 후보(CANDIDATE)로 저장한 행만 추정값을 내려주고, 추정이 없는 행은 null이다.
    private static Category suggested(Row row) {
        if(row.classificationStatus()!=ClassificationStatus.CANDIDATE) return null;
        return switch(row.category()) {
            case FIXED_SAVING -> Category.FIXED_SAVING_INVESTMENT;
            case FIXED_LIVING,FIXED_DEBT,VARIABLE_INCLUDED,VARIABLE_EXCLUDED,TRANSFER_DUPLICATE,SALARY,OTHER_INCOME -> Category.valueOf(row.category().name());
            default -> null;
        };
    }
    private static String accountRef(List<BankAccount> owned,Long id) {
        return owned.stream().filter(a->Objects.equals(a.getId(),id)).map(BankAccount::getSourceAccountKey).findFirst().orElse(null);
    }

    // 고객이 답한 분류는 출처를 CUSTOMER로 남겨 이후 자동 분류가 덮어쓰지 않게 한다.
    static void applyCustomerAnswer(BankTransaction t,TransactionCategory category,ClassificationStatus status,Boolean consumption) {
        t.setCategory(category);
        t.setClassificationStatus(status);
        t.setConsumptionIncluded(consumption);
        t.setClassificationSource(ClassificationSource.CUSTOMER);
    }
    static void applyCustomerAnswer(CardUsage t,TransactionCategory category,ClassificationStatus status,Boolean consumption) {
        t.setCategory(category);
        t.setClassificationStatus(status);
        t.setConsumptionIncluded(consumption);
        t.setClassificationSource(ClassificationSource.CUSTOMER);
    }

    @Transactional
    @Override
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
                applyCustomerAnswer(t,result.updated().category(),result.updated().classificationStatus(),result.updated().sourceConsumption());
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
                applyCustomerAnswer(t,result.updated().category(),result.updated().classificationStatus(),result.updated().sourceConsumption());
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
        // 출금이거나, 분류기가 후보로 남긴 은행 입금만 고객이 확인할 수 있다.
        boolean candidateIncome=row.direction()==TransactionDirection.IN && row.ref().source()==Source.BANK
            && row.classificationStatus()==ClassificationStatus.CANDIDATE;
        if(row.direction()!=TransactionDirection.OUT && !candidateIncome || row.dedupStatus()!=DedupStatus.CONFIRMED || row.reversalOfId()!=null
            || "06".equals(row.rawType()) || "07".equals(row.rawType())
            || row.classificationStatus()==ClassificationStatus.CONFIRMED
                && (row.category()==TransactionCategory.SALARY || row.category()==TransactionCategory.OTHER_INCOME)
            || row.ref().source()==Source.CARD && row.cardStatus()!=CardUsageStatus.APPROVED) return false;
        // 모호(AMBIGUOUS)·거절 연결만 있는 거래는 고객이 답할 수 있고, 확정·후보 연결이 있으면 자동 처리 대상이라 제외한다.
        return links.stream().noneMatch(m->m.getMatchStatus()!=TransactionMatchStatus.REJECTED && m.getMatchStatus()!=TransactionMatchStatus.AMBIGUOUS &&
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
