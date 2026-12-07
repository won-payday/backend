package com.won.payday.mydata.service;

import com.won.payday.global.domain.WonAmount;
import com.won.payday.account.domain.BankAccount;
import com.won.payday.ai.service.AssetCompositionCalculator;
import com.won.payday.ai.service.FinancialDataQueryService;
import com.won.payday.account.domain.Loan;
import com.won.payday.account.domain.SavingsContract;
import com.won.payday.account.domain.SecuritiesAccount;
import com.won.payday.account.domain.SecuritiesHolding;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.account.repository.LoanRepository;
import com.won.payday.account.repository.SavingsContractRepository;
import com.won.payday.account.repository.SecuritiesAccountRepository;
import com.won.payday.account.repository.SecuritiesHoldingRepository;
import com.won.payday.global.domain.FinanceEnums.ContractStatus;
import com.won.payday.mydata.dto.MydataDtos.Account;
import com.won.payday.mydata.dto.MydataDtos.AssetGroup;
import com.won.payday.mydata.dto.MydataDtos.AssetDistribution;
import com.won.payday.mydata.dto.MydataDtos.Assets;
import com.won.payday.mydata.dto.MydataDtos.Holding;
import com.won.payday.mydata.dto.MydataDtos.Institution;
import com.won.payday.mydata.dto.MydataDtos.ScopeResult;
import com.won.payday.mydata.dto.MydataDtos.Status;
import com.won.payday.mydata.dto.MydataDtos.PayrollRecommendation;
import com.won.payday.mydata.service.MockSourceReplay.Proof;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.payday.repository.PaydaySettingRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import static com.won.payday.ai.service.AssetCompositionCalculator.CASH_GRADE;
import static com.won.payday.ai.service.AssetCompositionCalculator.GRADE_PAYDAY_RULE;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 증빙이 있는 원화 잔액만 합산한다. 현재 구성 점수는 #56 공통 계산기를 사용한다. */
@Component
@RequiredArgsConstructor
public class MockAssetReader {
    private static final long MAX_KRW=WonAmount.MAX_KRW;
    private final BankAccountRepository bank;
    private final SavingsContractRepository saving;
    private final LoanRepository loan;
    private final SecuritiesAccountRepository securities;
    private final SecuritiesHoldingRepository holdings;
    private final PaydaySettingRepository settings;
    private final FinancialDataQueryService financialData;
    private final AssetCompositionCalculator scoreCalculator;
    private final PayrollRecommendationReader payrollRecommendation;

    public Assets empty() {
        var scopes=Arrays.stream(Scope.values()).map(s->new ScopeResult(s.endpoint,Status.UNKNOWN,null,null,false,"조회 필요")).toList();
        return new Assets(List.of(),List.of(),groups(null,null,null,null),null,null,null,null,null,null,null,
                List.of(),null,scopes,null);
    }

    public Assets read(long owner,Map<String,Proof> proof,OffsetDateTime readAt) {
        List<Account> accounts=new ArrayList<>();
        List<Holding> holdingRows=new ArrayList<>();
        Map<String,Long> holdingIds=new HashMap<>();
        var settingRows=settings.findAllOwnedByUserId(owner);
        var setting=settingRows.size()==1?settingRows.getFirst():null;
        Long cash=null,savings=null,investment=null,debt=null;
        PayrollRecommendation recommendation=null;
        var b=proof.get(Scope.BANK_DETAIL.key);
        if(complete(b) && complete(proof.get(Scope.BANK_ACCOUNT.key))
                && complete(proof.get(Scope.BANK_SAVINGS.key))) {
            var banks=bank.findAllOwnedByUserId(owner);
            var saves=saving.findAllOwnedByUserId(owner);
            if(count(b)==banks.size()+saves.size() && banks.stream().allMatch(a->ref(owner,a.getSourceAccountKey())
                    && matches(b,a.getSyncId(),a.getBalanceAsOf()) && "KRW".equals(a.getCurrencyCode()))
                    && saves.stream().allMatch(a->ref(owner,a.getSourceAccountKey()) && matches(b,a.getSyncId(),a.getBalanceAsOf()))) {
                for(var a:banks) accounts.add(new Account(a.getSourceAccountKey(),label(a.getProductName()),maskedSuffix(a.getAccountNumberMasked()),Institution.BANK,"BANK",
                        money(a.getBalance()),money(a.getWithdrawableAmount()),time(a.getBalanceAsOf()),
                        setting!=null&&Objects.equals(setting.getSalaryAccountId(),a.getId()),
                        setting!=null&&Objects.equals(setting.getLivingAccountId(),a.getId()),certainty(a.getBalance()),
                        Boolean.FALSE.equals(a.getIsMinus())?CASH_GRADE:null,Boolean.FALSE.equals(a.getIsMinus())?GRADE_PAYDAY_RULE:null));
                for(var a:saves) {
                    // 원금형 예적금만 현금성 6등급(내부 1점)으로 표시한다. 점수 계산과 같은 조건이다.
                    boolean cashLike=a.getStatus()==ContractStatus.ACTIVE&&a.getProductType()!=null;
                    accounts.add(new Account(a.getSourceAccountKey(),label(a.getProductName()),null,Institution.BANK,"SAVING",
                            money(a.getBalance()),money(a.getWithdrawableAmount()),time(a.getBalanceAsOf()),false,false,certainty(a.getBalance()),
                            cashLike?CASH_GRADE:null,cashLike?GRADE_PAYDAY_RULE:null, SavingsMaturityDisplay.fromVerifiedContract(a)));
                }
                recommendation=payrollRecommendation.read(owner,banks,proof);
                cash=sum(banks.stream().map(BankAccount::getBalance).toList());
                savings=sum(saves.stream().map(SavingsContract::getBalance).toList());
            }
        }
        var sec=proof.get(Scope.SEC_DETAIL.key);
        var holdingProof=proof.get(Scope.SEC_HOLDING.key);
        Long securitiesDebt=null;
        if(complete(sec) && complete(holdingProof) && complete(proof.get(Scope.SEC_ACCOUNT.key))) {
            var secs=securities.findAllOwnedByUserId(owner);
            var owned=holdings.findAllOwnedByUserId(owner);
            Map<Long,SecuritiesAccount> byId=new HashMap<>();
            secs.forEach(a->byId.put(a.getId(),a));
            if(count(sec)==secs.size() && count(holdingProof)==owned.size() &&
                    secs.stream().allMatch(a->ref(owner,a.getSourceAccountKey()) && "KRW".equals(a.getCurrencyCode())
                            && !Boolean.TRUE.equals(a.getIsAccountLink()) && matches(sec,a.getSyncId(),a.getValuationAt()))
                    && owned.stream().allMatch(a->ref(owner,a.getSourceHoldingKey()) && byId.containsKey(a.getAccountId())
                            && matches(holdingProof,a.getSyncId(),a.getValuationAt()))) {
                for(var a:secs) accounts.add(new Account(a.getSourceAccountKey(),"모의 증권계좌 (예수금)",null,Institution.SECURITIES,
                        "SECURITIES",money(a.getCashBalance()),money(a.getWithdrawableAmount()),time(a.getValuationAt()),false,false,certainty(a.getCashBalance()),
                        CASH_GRADE,GRADE_PAYDAY_RULE));
                for(var a:owned) {
                    if(Boolean.FALSE.equals(a.getIsExecution())) continue;
                    holdingIds.put(a.getSourceHoldingKey(),a.getId());
                    // 근거 대조 전 원천 등급은 확인되지 않은 값이므로 노출하지 않는다.
                    holdingRows.add(new Holding(a.getSourceHoldingKey(),byId.get(a.getAccountId()).getSourceAccountKey(),
                            label(a.getProductName()),"KRW",money(a.getValuationAmount()),null,null,null,
                            null,"UNCLASSIFIED",a.getHistoricalReturnRatio(),time(a.getValuationAt())));
                }
                cash=add(cash,sum(secs.stream().map(SecuritiesAccount::getCashBalance).toList()));
                investment=owned.stream().anyMatch(a->a.getIsExecution()==null)?null:
                        sum(owned.stream().filter(a->Boolean.TRUE.equals(a.getIsExecution())).map(SecuritiesHolding::getValuationAmount).toList());
                // 비영(非零) 증권 부채의 중복/포함 기준은 아직 확인되지 않았다.
                if(secs.stream().allMatch(a->Long.valueOf(0L).equals(a.getCreditLoanAmount())&&Long.valueOf(0L).equals(a.getMortgageAmount())))
                    securitiesDebt=0L;
            } else cash=null;
        } else cash=null;
        var loansProof=proof.get(Scope.BANK_LOAN_DETAIL.key);
        if(complete(loansProof) && complete(proof.get(Scope.BANK_LOAN.key))) {
            var rows=loan.findAllOwnedByUserId(owner);
            if(count(loansProof)==rows.size() && rows.stream().allMatch(a->matches(loansProof,a.getSyncId(),a.getBalanceAsOf())
                    && Objects.equals(a.getReportedLoanBalance(),a.getRemainingPrincipal()))) {
                debt=add(sum(rows.stream().map(Loan::getReportedLoanBalance).toList()),securitiesDebt);
            }
        }
        Long total=add(add(cash,savings),investment);
        Long net=total==null||debt==null?null:total-debt;
        var scopes=Arrays.stream(Scope.values()).map(s->{
            Proof p=proof.get(s.key);
            ScopeResult r=p==null?null:p.result();
            return r==null?new ScopeResult(s.endpoint,Status.UNKNOWN,null,null,false,"조회 필요"):
                    new ScopeResult(s.endpoint,r.status(),r.asOf(),r.itemCount(),r.allPagesFetched(),r.warning());
        }).toList();
        String asOf=accounts.isEmpty()&&holdingRows.isEmpty()&&total==null?null:
                scopes.stream().map(ScopeResult::asOf).filter(Objects::nonNull).findFirst().orElse(null);
        // 기존 조회 그룹의 전체 보유 범위가 유효할 때만 구성 합계를 계산한다.
        AssetCompositionCalculator.Result score=null;
        if(total!=null&&asOf!=null) {
            var snapshot=financialData.read(owner,readAt);
            var composition=scoreCalculator.snapshot(snapshot,OffsetDateTime.parse(asOf),true,true);
            var value=composition.result();
            if(Objects.equals(total,add(add(value.classified(),value.unclassified()),value.excluded()))) {
                score=value;
                holdingRows=holdingRows.stream().map(h->{
                    var classification=composition.holdings().get(holdingIds.get(h.holdingRef()));
                    if(classification==null||classification.score()==null)return h;
                    boolean official=AssetCompositionCalculator.GRADE_OFFICIAL.equals(classification.gradeSource());
                    return new Holding(h.holdingRef(),h.accountRef(),h.label(),h.currency(),h.valuationKrw(),
                            classification.score(),classification.grade(),official?classification.grade():null,
                            classification.gradeSource(),"CLASSIFIED",h.pastReturn(),h.asOf());
                }).toList();
            }
        }
        return new Assets(List.copyOf(accounts),List.copyOf(holdingRows),groups(cash,savings,investment,debt),
                total,debt,net,score==null?null:score.score(),score==null?null:score.classified(),
                score==null?null:score.unclassified(),score==null?null:score.excluded(),
                score==null?List.of():score.distribution().stream().map(d->new AssetDistribution(d.score(),d.amount())).toList(),
                score==null?null:AssetCompositionCalculator.POLICY,scopes,asOf,recommendation);
    }

    private static boolean complete(Proof p) { return p!=null&&p.complete(); }
    private static int count(Proof p) { return p.result().itemCount()==null?-1:p.result().itemCount(); }
    private static boolean matches(Proof p,Long sync,OffsetDateTime asOf) {
        return sync!=null && p.evidenceIds().contains(sync) && asOf!=null && p.result().asOf()!=null
                && asOf.toInstant().equals(OffsetDateTime.parse(p.result().asOf()).toInstant());
    }
    // Existing synthetic keys remain supported. Signup keys must additionally match
    // the authenticated owner's namespace; an arbitrary SG prefix is never accepted.
    // Repository ownership and current proof checks are still mandatory above.
    static boolean ref(long owner,String value) {
        if(owner<=0||value==null||value.length()>128)return false;
        String prefix="SG"+owner+"-";
        String local=value.startsWith(prefix)?value.substring(prefix.length()):value;
        return local.matches("P0[1-5]-[A-Za-z0-9_-]{1,120}");
    }
    private static String label(String value) { return value==null||value.isBlank()?"모의 금융상품":value; }
    // 검증된 마스킹 원천만 마지막 네 자리 표시용으로 제공. 전체 번호/임의 문자열은 차단한다.
    static String maskedSuffix(String value) {
        return value!=null&&value.matches("[*]{1,96}[0-9]{4}")?"****"+value.substring(value.length()-4):null;
    }
    private static String time(OffsetDateTime value) { return value==null?null:value.toString(); }
    private static String certainty(Long value) { return money(value)==null?"UNKNOWN":"CONFIRMED"; }
    private static Long money(Long value) { return value==null||value<0||value>MAX_KRW?null:value; }
    private static Long sum(List<Long> values) {
        Long n=0L;
        for(Long value:values) n=add(n,money(value));
        return n;
    }
    private static Long add(Long a,Long b) {
        if(a==null||b==null||a<0||b<0||a>MAX_KRW-b) return null;
        return a+b;
    }
    private static List<AssetGroup> groups(Long cash,Long savings,Long investment,Long debt) {
        Long denominator=add(add(add(cash,savings),investment),debt);
        return List.of(group("CASH",cash,denominator),group("SAVING",savings,denominator),
                group("INVESTMENT",investment,denominator),group("DEBT",debt,denominator));
    }
    private static AssetGroup group(String kind,Long amount,Long denominator) {
        BigDecimal ratio=amount==null||denominator==null||denominator==0?null:
                BigDecimal.valueOf(amount).divide(BigDecimal.valueOf(denominator),10,RoundingMode.HALF_UP);
        return new AssetGroup(kind,amount,ratio);
    }
}
