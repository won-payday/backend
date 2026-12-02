package com.won.payday.ai.service;

import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.ai.dto.FinancialSnapshot.SecuritiesHoldingRow;
import com.won.payday.ai.dto.FinancialSnapshot.ProductScoreEvidenceRow;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import static com.won.payday.ai.service.SavingInvestmentCalculator.money;
import static com.won.payday.ai.service.SavingInvestmentCalculator.sum;

/** API-05와 공통 분석이 공유하는 현재 보유 구성 계산. 실제 매수/목표 설정은 하지 않는다. */
@Component
@RequiredArgsConstructor
public class AssetCompositionCalculator {
    private final V5JsonSchemaValidator schema;
    public static final String POLICY = "PAYDAY_SCORE_20261201_REVIEW";
    private static final ZoneId SEOUL=ZoneId.of("Asia/Seoul");
    public record Position(String ref,Long valuation,Integer score,boolean excluded) {}
    public record Distribution(int score,long amount) {}
    public record Result(BigDecimal score,Long classified,Long unclassified,Long excluded,List<Distribution> distribution) {}
    public record Classification(Integer score,Integer grade,String reason,Long evidenceId) {}
    public record SnapshotScore(Result result,Map<Long,Classification> holdings) {}

    public Result aggregate(List<Position> positions,boolean complete) {
        Set<String> seen=new HashSet<>();
        long[] bins=new long[6];
        Long classified=0L,unclassified=0L,excluded=0L;
        BigDecimal weighted=BigDecimal.ZERO;
        for (var p:positions) {
            if (p.ref()==null || !seen.add(p.ref())) throw new IllegalStateException("자산 원천 중복");
            if (!money(p.valuation())) { complete=false; continue; }
            if (p.excluded()) excluded=sum(excluded,p.valuation());
            else if (p.score()==null || p.score()<1 || p.score()>6) unclassified=sum(unclassified,p.valuation());
            else {
                classified=sum(classified,p.valuation());
                Long next=sum(bins[p.score()-1],p.valuation());
                if (next==null) complete=false; else bins[p.score()-1]=next;
                weighted=weighted.add(BigDecimal.valueOf(p.valuation()).multiply(BigDecimal.valueOf(p.score())));
            }
        }
        if (sum(classified,unclassified,excluded)==null) complete=false;
        if (!complete) return new Result(null,null,null,null,List.of());
        List<Distribution> dist=new ArrayList<>();
        for(int i=0;i<6;i++) if(bins[i]>0) dist.add(new Distribution(i+1,bins[i]));
        return new Result(classified==0?null:weighted.divide(BigDecimal.valueOf(classified),8,RoundingMode.HALF_UP),
                classified,unclassified,excluded,List.copyOf(dist));
    }

    /** 공식 펀드/ETF 등급만 반전한다. 구 STABLE/RISK 라벨은 현재 점수 근거가 아니다. */
    public Classification classify(SecuritiesHoldingRow holding,ProductScoreEvidenceRow e,LocalDate valuationDate) {
        if (e==null || holding.productId()==null || !Objects.equals(holding.productId(),e.productId())
                || !Objects.equals(holding.scoreEvidenceId(),e.id()) || !POLICY.equals(e.policyVersion())
                || !"CLASSIFIED".equals(e.scoreStatus()) || !"FUND_ETF".equals(e.instrumentKind())
                || !Set.of("FUND","ETF").contains(holding.productType()==null?"":holding.productType())
                || !"OFFICIAL".equals(e.basisType()) || e.sourceAsOf()==null || valuationDate==null
                || e.sourceAsOf().isAfter(valuationDate) || e.sourceUrl()==null || e.sourceUrl().isBlank()
                || e.officialRiskGrade()==null || e.officialRiskGrade()<1 || e.officialRiskGrade()>6
                || !Objects.equals(holding.riskGrade(),e.officialRiskGrade()) || e.internalScore()==null
                || e.internalScore()!=7-e.officialRiskGrade())
            return new Classification(null,null,"위험등급·종목·기준일·분류 근거 확인 필요",null);
        return new Classification(e.internalScore().intValue(),e.officialRiskGrade(),"확인된 공식 위험등급",e.id());
    }

    /** 이미 검증된 현재 조회 그룹의 원화 보유액만 사용한다. */
    public SnapshotScore snapshot(FinancialSnapshot data,OffsetDateTime sourceAsOf,boolean bankComplete,boolean securitiesComplete) {
        if (sourceAsOf==null || sourceAsOf.isAfter(data.dataAsOf()))
            throw new IllegalStateException("자산 기준시각 불일치");
        List<Position> rows=new ArrayList<>();
        Map<Long,Classification> classifications=new LinkedHashMap<>();
        LocalDate day=sourceAsOf.atZoneSameInstant(SEOUL).toLocalDate();
        boolean complete=bankComplete&&securitiesComplete;
        if (bankComplete) {
            var settings=data.paydaySettings();
            Long living=settings.size()==1?settings.getFirst().livingAccountId():null;
            Map<Long,Long> excludes=new HashMap<>();
            Set<Long> seenAccounts=new HashSet<>();
            Set<Long> uncertain=new HashSet<>();
            // 생활비·여유금·대출/적금 대기금은 투자자산으로 새로 계상하지 않는다.
            // 실제 확인 근거가 없는 목적성 금액은 제외액 확정도 하지 않는다.
            Set<String> reservationKeys=new HashSet<>();
            for(var r:data.fundReservations()) {
                if (Set.of("USED","RELEASED").contains(r.status()==null?"":r.status())) continue;
                if (!reservationKeys.add(r.reservationKey()) || !"ACTIVE".equals(r.status()) || !money(r.remainingAmount())
                        || !money(r.reservedAmount()) || r.remainingAmount()>r.reservedAmount()
                        || !Set.of("MOCK_BANK","CUSTOMER_CONFIRMED").contains(r.sourceType()==null?"":r.sourceType())
                        || r.asOf()==null || r.asOf().isAfter(sourceAsOf)) { uncertain.add(r.accountId()); continue; }
                boolean actual=false;
                try { actual=r.evidenceJson()!=null && Boolean.TRUE.equals(schema.readObject(r.evidenceJson()).get("actualBankOrCustomerConfirmation")); }
                catch (BusinessException e) { actual=false; }
                var linked=data.allocationItemFundings().stream().anyMatch(f->Objects.equals(f.reservationId(),r.id()))
                        || r.plannedCashflowId()!=null&&data.currentAllocationItems().stream().anyMatch(i->Objects.equals(i.plannedCashflowId(),r.plannedCashflowId()))
                        || r.plannedCashflowId()!=null&&data.transactionMatches().stream().anyMatch(m->Objects.equals(m.plannedCashflowId(),r.plannedCashflowId())
                                && !"REJECTED".equals(m.matchStatus()));
                var flow=r.plannedCashflowId()==null?null:data.plannedCashflows().stream().filter(x->Objects.equals(x.id(),r.plannedCashflowId())).findFirst().orElse(null);
                boolean purpose=Set.of("LIVING","EXTRA_CASH","DEBT","SAVING","OTHER").contains(r.purpose()==null?"":r.purpose());
                boolean flowKnown=r.plannedCashflowId()==null?Set.of("LIVING","EXTRA_CASH","OTHER").contains(r.purpose()==null?"":r.purpose())
                        :flow!=null&&Objects.equals(flow.paymentAccountId(),r.accountId())&&"SCHEDULED".equals(flow.status())
                        &&"OUT".equals(flow.direction())&&flow.processedAt()==null&&flow.matchedTransactionId()==null
                        &&money(flow.amount())&&r.remainingAmount()<=flow.amount();
                if(!actual||linked||!purpose||!flowKnown||!seenAccounts.add(r.accountId())) {uncertain.add(r.accountId());continue;}
                excludes.put(r.accountId(),r.remainingAmount());
            }
            for(var item:data.currentAllocationItems())
                if (!Set.of("COMPLETED","CANCELLED").contains(item.status()==null?"":item.status()))
                    uncertain.add(item.paymentAccountId());
            for(var account:data.bankAccounts()) {
                boolean known="KRW".equals(account.currencyCode())&&account.balanceAsOf()!=null
                        && account.balanceAsOf().isEqual(sourceAsOf)&&money(account.balance());
                if(!known) { complete=false; continue; }
                boolean livingAccount=living!=null&&living.equals(account.id());
                long reserved=excludes.getOrDefault(account.id(),0L);
                boolean uncertainCash=uncertain.contains(account.id()) || reserved>account.balance()
                        || !money(account.withdrawableAmount()) || reserved>account.withdrawableAmount();
                // 생활비 전용 계좌는 저축투자 분모에서 제외. 목적성 분리가 모호한 계좌는 미분류.
                if(livingAccount&&!uncertainCash) {
                    rows.add(new Position("bank-"+account.id(),account.balance(),null,true));
                } else if(uncertainCash) {
                    rows.add(new Position("bank-"+account.id(),account.balance(),null,false));
                } else {
                    if(reserved>0) rows.add(new Position("excluded-bank-"+account.id(),reserved,null,true));
                    boolean free=living!=null&&"ACTIVE".equals(account.accountStatus())&&Boolean.FALSE.equals(account.isMinus());
                    rows.add(new Position("bank-"+account.id(),account.balance()-reserved,free?1:null,false));
                }
            }
            for(var saving:data.savingsContracts()) {
                boolean known=saving.balanceAsOf()!=null&&saving.balanceAsOf().isEqual(sourceAsOf)&&money(saving.balance());
                if(!known) {complete=false;continue;}
                Integer score=Set.of("DEPOSIT","SAVINGS").contains(saving.productType()==null?"":saving.productType())
                        && "ACTIVE".equals(saving.status())?1:null;
                rows.add(new Position("saving-"+saving.id(),saving.balance(),score,false));
            }
        }
        if(securitiesComplete) {
            Map<Long,FinancialSnapshot.SecuritiesAccountRow> accounts=new HashMap<>();
            for(var account:data.securitiesAccounts()) {
                if(accounts.putIfAbsent(account.id(),account)!=null) throw new IllegalStateException("증권계좌 중복");
                boolean known="KRW".equals(account.currencyCode())&&Boolean.FALSE.equals(account.isAccountLink())
                        && account.valuationAt()!=null&&account.valuationAt().isEqual(sourceAsOf)&&money(account.cashBalance());
                if(!known){complete=false;continue;}
                rows.add(new Position("securities-"+account.id(),account.cashBalance(),1,false));
            }
            Map<Long,ProductScoreEvidenceRow> evidence=new HashMap<>();
            for(var e:data.productScoreEvidence())
                if(evidence.putIfAbsent(e.id(),e)!=null) throw new IllegalStateException("등급 근거 중복");
            for(var holding:data.securitiesHoldings()) {
                // 가정 매수 데이터는 현재 보유에 포함하지 않는다.
                if(Boolean.FALSE.equals(holding.isExecution())) continue;
                var account=accounts.get(holding.accountId());
                if(account==null||!Boolean.TRUE.equals(holding.isExecution())||!"KRW".equals(account.currencyCode())
                        || !Boolean.FALSE.equals(account.isAccountLink()) || holding.valuationAt()==null
                        || !holding.valuationAt().isEqual(sourceAsOf)||!money(holding.valuationAmount())) {complete=false;continue;}
                var classification=classify(holding,evidence.get(holding.scoreEvidenceId()),day);
                classifications.put(holding.id(),classification);
                rows.add(new Position("holding-"+holding.id(),holding.valuationAmount(),classification.score(),false));
            }
        }
        return new SnapshotScore(aggregate(rows,complete),Map.copyOf(classifications));
    }

    /** 검증된 이전 분류자산에서 현금 1점만 이동하는 단독 시나리오. 총자산 신규 유입/매수 혼용 금지. */
    public Result hypotheticalTransfer(Result current,long transfer,Integer purchaseScore,boolean alreadyClassifiedCash) {
        if(current==null||current.classified()==null||current.unclassified()==null||current.excluded()==null
                || !money(transfer)||purchaseScore!=null&&(purchaseScore<1||purchaseScore>6)) return aggregate(List.of(),false);
        Map<Integer,Long> bins=new LinkedHashMap<>();
        for(var b:current.distribution()) bins.put(b.score(),b.amount());
        // 기존 자산에 포함되지 않았는지 모르는 돈은 추가하지 않는다. 호출자가 명시적으로 검증한 경우만.
        if (alreadyClassifiedCash) {
            long cash=bins.getOrDefault(1,0L);
            if(transfer>cash)return aggregate(List.of(),false);
            bins.put(1,cash-transfer);
        }
        int destination=purchaseScore==null?1:purchaseScore;
        Long amount=sum(bins.getOrDefault(destination,0L),transfer);
        if(amount==null)return aggregate(List.of(),false);
        bins.put(destination,amount);
        List<Position> positions=new ArrayList<>();
        bins.forEach((k,v)->positions.add(new Position("bin-"+k,v,k,false)));
        positions.add(new Position("unclassified",current.unclassified(),null,false));
        positions.add(new Position("excluded",current.excluded(),null,true));
        return aggregate(positions,true);
    }
}
