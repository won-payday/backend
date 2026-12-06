package com.won.payday.execution.service;

import com.won.payday.account.domain.*;
import com.won.payday.account.repository.*;
import com.won.payday.ai.service.DebtRepaymentCalculator;
import com.won.payday.ai.service.SavingInvestmentCalculator;
import com.won.payday.allocation.domain.AllocationItem;
import com.won.payday.allocation.service.AllocationPlanReference;
import com.won.payday.dashboard.dto.DashboardDtos.QuoteView;
import com.won.payday.dashboard.dto.DashboardDtos.Certainty;
import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.mydata.service.MockSourceReplay;
import com.won.payday.product.repository.ProductTermsRepository;
import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 최신 원천과 계약 조건 검산. 승인·확인만 수행하며 금융 데이터를 변경하지 않는다. */
@Component
@RequiredArgsConstructor
public class ExecutionConditionVerifier {
    private static final ZoneId KST=ZoneId.of("Asia/Seoul");
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final LoanRepository loans;
    private final LoanRepaymentQuoteRepository quotes;
    private final SavingsContractRepository savings;
    private final SavingsDepositRepository deposits;
    private final SecuritiesAccountRepository securities;
    private final ProductTermsRepository terms;
    private final PlannedCashflowRepository flows;

    public record Condition(String fingerprint,Long capacity,QuoteView quote) {}

    public Condition verify(long owner,AllocationItem item,BankAccount account,VerifiedSync proof,
                            OffsetDateTime now,long remaining,QuoteView displayedQuote) {
        if(account==null || !Objects.equals(account.getId(),item.getPaymentAccountId())
                || !Objects.equals(account.getUserId(),owner) || !bankVerified(account,proof)
                || item.getScheduledDate()==null || item.getPlannedCashflowId()!=null
                || item.getExecutionTiming()==ExecutionTiming.KEEP) throw unavailable();
        LocalDate today=now.atZoneSameInstant(KST).toLocalDate();
        LocalDate day=item.getScheduledDate();
        if(day.isBefore(today)) throw unavailable();
        List<Object> facts=new ArrayList<>(Arrays.asList(item.getId(),item.getPlanId(),item.getPlanVersion(),
                item.getPaymentAccountId(),item.getPurpose(),item.getExecutionTiming(),day,item.getPlannedAmount(),
                item.getExecutionTotalAmount(),item.getLoanId(),item.getSavingsContractId(),item.getSecuritiesAccountId()));
        Long capacity;
        QuoteView quote=null;
        switch(item.getPurpose()) {
            case SECURITIES_DEPOSIT -> {
                var target=securities.findOwnedById(item.getSecuritiesAccountId(),owner).orElseThrow(ExecutionConditionVerifier::unavailable);
                if(!"KRW".equals(target.getCurrencyCode()) || !Boolean.FALSE.equals(target.getIsAccountLink())
                        || !money(target.getCashBalance()) || !same(target.getValuationAt(),proof.sourceAsOf())
                        || !evidence(proof,Scope.SEC_DETAIL,target.getSyncId())) throw unavailable();
                facts.addAll(Arrays.asList(target.getId(),target.getCurrencyCode(),target.getAccountType(),target.getIsAccountLink(),target.getLinkedBankAccountId()));
                capacity=remaining;
            }
            case EXTRA_REPAYMENT -> {
                var loan=loans.findOwnedById(item.getLoanId(),owner).orElseThrow(ExecutionConditionVerifier::unavailable);
                var original=quotes.findOwnedById(item.getQuoteId(),owner).orElseThrow(ExecutionConditionVerifier::quoteChanged);
                if(loan.getStatus()!=ContractStatus.ACTIVE || !Objects.equals(loan.getRepayAccountId(),account.getId())
                        || !same(loan.getBalanceAsOf(),proof.sourceAsOf()) || !evidence(proof,Scope.BANK_LOAN_DETAIL,loan.getSyncId())
                        || !Objects.equals(original.getLoanId(),loan.getId()) || !Objects.equals(original.getExecutionDate(),day)
                        || !positive(original.getPrincipalAmount()) || !money(loan.getRemainingPrincipal())
                        || original.getPrincipalAmount()>loan.getRemainingPrincipal()
                        || !Boolean.TRUE.equals(loan.getPartialRepaymentAllowed()) || !positive(loan.getMinimumPartialRepayment())
                        || original.getPrincipalAmount()<loan.getMinimumPartialRepayment()
                        || loan.getMaximumPartialRepayment()!=null && (!positive(loan.getMaximumPartialRepayment())
                        || original.getPrincipalAmount()>loan.getMaximumPartialRepayment())) throw quoteChanged();
                String loanRef=Long.toString(loan.getId());
                var list=quotes.findOwnedByLoanId(owner,loan.getId()).stream().map(q->new DebtRepaymentCalculator.Quote(
                        AllocationPlanReference.quote(owner,q),loanRef,q.getExecutionDate(),q.getPrincipalAmount(),
                        q.getPrepaymentFeeAmount(),q.getAccruedInterestAmount(),q.getSettlementInterestAmount(),
                        q.getOtherSettlementAmount(),q.getTotalDebitAmount(),q.getComparisonEndDate(),q.getComparisonInterestAmount(),
                        q.getQuoteAsOf(),q.getQuoteValidUntil(),q.getQuoteSource(),q.getVerificationStatus().name())).toList();
                var assessed=new DebtRepaymentCalculator().assess(list,loanRef,day,original.getPrincipalAmount(),
                        now,remaining,WonAmount.MAX_KRW);
                if(!Boolean.TRUE.equals(assessed.feasible()) || assessed.quote()==null || displayedQuote==null
                        || !assessed.quote().ref().equals(displayedQuote.quoteRef())) throw quoteChanged();
                var q=assessed.quote();
                quote=new QuoteView(q.ref(),q.principal(),q.fee(),q.settlementInterest(),q.otherCost(),
                        assessed.totalDebit(),q.executionDate(),q.validUntil(),"MOCK_BANK",
                        assessed.quoteUsableNow()?Certainty.CONFIRMED:Certainty.CONDITIONAL);
                // 견적 내용의 지문과 검증된 약정은 승인 당시 조건과 비교한다.
                facts.addAll(Arrays.asList(loan.getId(),loan.getAppliedTermsId(),loan.getInterestRate(),
                        loan.getPartialRepaymentAllowed(),loan.getMinimumPartialRepayment(),loan.getMaximumPartialRepayment(),q.ref()));
                capacity=quote.totalDebitKrw();
            }
            case SAVING_DEPOSIT -> {
                // 분석의 V5SavingInvestmentAnalysis.capacity/admissibleOptional과 같은 보수적 경계.
                // 미래 월 추가납입 및 미확인 FREE 후반부 한도는 정상 후보가 아니므로 승인에서 허용하지 않는다.
                // 기존 기관 자동납입은 KEEP이며 이 직접 실행 분기를 호출하지 않는다.
                var s=savings.findOwnedById(item.getSavingsContractId(),owner).orElseThrow(ExecutionConditionVerifier::unavailable);
                if(s.getStatus()!=ContractStatus.ACTIVE || s.getAccumulationType()!=AccumulationType.FLEXIBLE
                        || s.getProductType()!=SavingsProductType.SAVINGS || !Objects.equals(s.getPaymentAccountId(),account.getId())
                        || !same(s.getBalanceAsOf(),proof.sourceAsOf()) || !evidence(proof,Scope.BANK_DETAIL,s.getSyncId())
                        || !money(s.getBalance()) || s.getSubscribedAt()==null || s.getMaturityDate()==null
                        || !day.isBefore(s.getMaturityDate()) || !YearMonth.from(day).equals(YearMonth.from(today))
                        || !Boolean.TRUE.equals(s.getAdditionalDepositAllowed()) || !money(s.getMonthlyDepositLimit())
                        || s.getProductId()==null || s.getAppliedTermsId()==null || s.getAppliedBaseRate()==null
                        || s.getAppliedBaseRate().signum()<0 || s.getAppliedBaseRate().compareTo(BigDecimal.ONE)>0) throw unavailable();
                var t=terms.findAllByProductIdOrderByIdAsc(s.getProductId()).stream()
                        .filter(v->Objects.equals(v.getId(),s.getAppliedTermsId())).findFirst().orElseThrow(ExecutionConditionVerifier::unavailable);
                if(t.getEffectiveFrom()==null || s.getSubscribedAt().isBefore(t.getEffectiveFrom())
                        || t.getEffectiveTo()!=null && s.getSubscribedAt().isAfter(t.getEffectiveTo())) throw unavailable();
                Map<?,?> rule;
                try { rule=JSON.readValue(t.getRulesJson(),Map.class); }
                catch(RuntimeException invalid) { throw unavailable(); }
                boolean free="FREE".equals(rule.get("publicProductKey")),won="WON".equals(rule.get("publicProductKey"));
                boolean mock="MOCK_CONTRACT".equals(rule.get("source")) && t.getTermsVersion()!=null
                        && t.getTermsVersion().startsWith("MOCK-CONTRACT-") && (free||won)
                        && numericEquals(rule.get("base_rate"),s.getAppliedBaseRate())
                        && numericEquals(rule.get("monthly_limit"),BigDecimal.valueOf(s.getMonthlyDepositLimit()));
                Object interest=rule.get("interest");
                Object freeRule=interest instanceof Map<?,?> m?m.get("free_installment"):null;
                boolean official=t.getVerificationStatus()==VerificationStatus.VERIFIED && freeRule instanceof Map<?,?> m
                        && "SIMPLE_PER_DEPOSIT".equals(m.get("method")) && Boolean.TRUE.equals(m.get("start_inclusive"))
                        && Boolean.FALSE.equals(m.get("maturity_date_inclusive")) && "FLOOR_KRW_AFTER_SUM".equals(m.get("rounding"))
                        && Set.of("360","365","366").contains(Objects.toString(m.get("day_count_denominator"),""));
                if(!mock && !official)throw unavailable();
                if(free && !day.isBefore(s.getSubscribedAt().plusDays(ChronoUnit.DAYS.between(s.getSubscribedAt(),s.getMaturityDate())*2/3)))
                    throw unavailable();
                long total=0,paid=0;
                Set<Long> bankIds=new HashSet<>();
                for(var d:deposits.findAllOwnedByUserId(owner)) {
                    if(!Objects.equals(d.getContractId(),s.getId()) || d.getStatus()==FinancialTransactionStatus.CANCELLED)continue;
                    if(d.getStatus()!=FinancialTransactionStatus.COMPLETED || d.getTransactionType()!=SavingsTransactionType.DEPOSIT
                            || d.getReversalOfId()!=null || d.getTransactionDate()==null || d.getTransactionDate().isAfter(today)
                            || !positive(d.getAmount()) || !evidence(proof,Scope.BANK_TRANSACTION,d.getSyncId())
                            || d.getBankTransactionId()!=null&&!bankIds.add(d.getBankTransactionId()))throw unavailable();
                    total=add(total,d.getAmount());
                    if(YearMonth.from(d.getTransactionDate()).equals(YearMonth.from(day)))paid=add(paid,d.getAmount());
                }
                if(total!=s.getBalance())throw unavailable();
                for(var f:flows.findAllOwnedByUserId(owner)) {
                    if(!Objects.equals(f.getSavingsContractId(),s.getId()) || f.getStatus()==PlannedCashflowStatus.CANCELLED
                            || f.getStatus()==PlannedCashflowStatus.PAID)continue;
                    if(f.getExpectedProcessingDate()==null || !money(f.getAmount()) || f.getStatus()!=PlannedCashflowStatus.SCHEDULED
                            && f.getStatus()!=PlannedCashflowStatus.PARTIALLY_PAID)throw unavailable();
                    if(YearMonth.from(f.getExpectedProcessingDate()).equals(YearMonth.from(day)))paid=add(paid,f.getAmount());
                }
                capacity=new SavingInvestmentCalculator().additionalCapacity(s.getAccumulationType().name(),
                        s.getMonthlyDepositLimit(),paid,s.getAdditionalDepositAllowed());
                if(capacity==null)throw unavailable();
                facts.addAll(Arrays.asList(s.getId(),s.getAppliedTermsId(),t.getTermsVersion(),MockSourceReplay.sha256(t.getRulesJson()),
                        s.getAppliedBaseRate(),s.getSubscribedAt(),s.getMaturityDate(),s.getMonthlyDepositLimit(),s.getAdditionalDepositAllowed()));
            }
            default -> throw unavailable();
        }
        return new Condition(MockSourceReplay.sha256(JSON.writeValueAsString(facts)),capacity,quote);
    }

    static boolean bankVerified(BankAccount a,VerifiedSync p) {
        return "KRW".equals(a.getCurrencyCode()) && "ACTIVE".equals(a.getAccountStatus())
                && Boolean.FALSE.equals(a.getIsMinus()) && money(a.getBalance()) && money(a.getWithdrawableAmount())
                && same(a.getBalanceAsOf(),p.sourceAsOf()) && evidence(p,Scope.BANK_DETAIL,a.getSyncId());
    }
    private static boolean evidence(VerifiedSync p,Scope scope,Long id) {
        var e=p.proofs().get(scope.key);
        return id!=null && e!=null && e.complete() && e.evidenceIds().contains(id);
    }
    private static boolean same(OffsetDateTime a,OffsetDateTime b) { return a!=null && b!=null && a.isEqual(b); }
    private static boolean numericEquals(Object a,BigDecimal b) {
        try { return a instanceof Number && b.compareTo(new BigDecimal(a.toString()))==0; }
        catch(NumberFormatException e) { return false; }
    }
    private static boolean money(Long x) { return WonAmount.isValid(x); }
    private static boolean positive(Long x) { return money(x)&&x>0; }
    private static long add(long a,long b) {
        if(a<0||b<0||a>WonAmount.MAX_KRW-b)throw unavailable();
        return a+b;
    }
    private static BusinessException unavailable() { return new BusinessException(ErrorCode.PLAN_NOT_EXECUTABLE); }
    private static BusinessException quoteChanged() { return new BusinessException(ErrorCode.QUOTE_CHANGED); }
}
