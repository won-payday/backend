package com.won.payday.ai.service;

import com.won.payday.ai.dto.FinancialSnapshot;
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
import org.springframework.stereotype.Component;
import static com.won.payday.ai.service.SavingInvestmentCalculator.money;
import static com.won.payday.ai.service.SavingInvestmentCalculator.sum;

/** API-05와 공통 분석이 공유하는 현재 보유 구성 계산. 실제 매수/목표 설정은 하지 않는다. */
@Component
public class AssetCompositionCalculator {
    public static final String POLICY = "PAYDAY_SCORE_20261201_REVIEW";
    private static final ZoneId SEOUL=ZoneId.of("Asia/Seoul");
    public record Position(String ref,Long valuation,Integer score,boolean excluded) {}
    public record Distribution(int score,long amount) {}
    public record Result(BigDecimal score,Long classified,Long unclassified,Long excluded,List<Distribution> distribution) {}
    public record Classification(Integer score,Integer grade,String gradeSource,String reason,Long evidenceId) {}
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

    /** 자체 규칙 점수의 등급 출처. 공식 펀드/ETF 등급과 구분해 화면에 표시한다. */
    public static final String GRADE_OFFICIAL="OFFICIAL";
    public static final String GRADE_PAYDAY_RULE="PAYDAY_RULE";
    /** 예적금·예수금 같은 원금형 현금성 자산의 표시 등급(내부 점수 1점). */
    public static final int CASH_GRADE=6;
    // 국내 선순위 회사채 신용등급 → 내부 점수. AA- 이상 2, A 3, BBB 4, BB 5, B+ 이하 6.
    private static final Map<String,Integer> BOND_RATING_SCORE=bondRatingScores();

    private static Map<String,Integer> bondRatingScores() {
        Map<String,Integer> m=new HashMap<>();
        for(var r:List.of("AAA","AA+","AA","AA-")) m.put(r,2);
        for(var r:List.of("A+","A","A-")) m.put(r,3);
        for(var r:List.of("BBB+","BBB","BBB-")) m.put(r,4);
        for(var r:List.of("BB+","BB","BB-")) m.put(r,5);
        for(var r:List.of("B+","B","B-","CCC+","CCC","CCC-","CC","C","D")) m.put(r,6);
        return Map.copyOf(m);
    }

    /**
     * 확인된 근거가 있는 보유상품만 분류한다. 구 STABLE/RISK 라벨은 현재 점수 근거가 아니다.
     * 펀드/ETF는 공식 위험등급을 7-등급으로 반전하고, 보통주·국고채·국내 회사채는 서비스 규칙 점수를 쓴다.
     */
    public Classification classify(SecuritiesHoldingRow holding,ProductScoreEvidenceRow e,LocalDate valuationDate) {
        if (e==null || holding.productId()==null || !Objects.equals(holding.productId(),e.productId())
                || !Objects.equals(holding.scoreEvidenceId(),e.id()) || !POLICY.equals(e.policyVersion())
                || !"CLASSIFIED".equals(e.scoreStatus()) || e.sourceAsOf()==null || valuationDate==null
                || e.sourceAsOf().isAfter(valuationDate) || e.sourceUrl()==null || e.sourceUrl().isBlank()
                || e.internalScore()==null || e.internalScore()<1 || e.internalScore()>6
                || !Set.of("OFFICIAL","SERVICE_ASSUMPTION").contains(e.basisType()==null?"":e.basisType()))
            return unclassified();
        String type=holding.productType()==null?"":holding.productType();
        int score=e.internalScore();
        String kind=e.instrumentKind()==null?"":e.instrumentKind();
        return switch(kind) {
            case "FUND_ETF" -> Set.of("FUND","ETF").contains(type) && "OFFICIAL".equals(e.basisType())
                    && e.officialRiskGrade()!=null && e.officialRiskGrade()>=1 && e.officialRiskGrade()<=6
                    && Objects.equals(holding.riskGrade(),e.officialRiskGrade()) && score==7-e.officialRiskGrade()
                    ? new Classification(score,e.officialRiskGrade(),GRADE_OFFICIAL,"확인된 공식 위험등급",e.id()) : unclassified();
            case "DOMESTIC_STOCK" -> "STOCK".equals(type)&&score==5 ? rule(score,"국내 보통주 서비스 규칙",e.id()) : unclassified();
            case "FOREIGN_STOCK" -> "STOCK".equals(type)&&score==6 ? rule(score,"해외 보통주 서비스 규칙",e.id()) : unclassified();
            case "GOVERNMENT_BOND" -> "BOND".equals(type)&&score==1 ? rule(score,"국고채 서비스 규칙",e.id()) : unclassified();
            case "DOMESTIC_BOND" -> {
                Integer expected=bondScore(e);
                yield "BOND".equals(type)&&expected!=null&&score==expected
                        ? rule(score,"국내 회사채 신용등급 서비스 규칙",e.id()) : unclassified();
            }
            default -> unclassified();
        };
    }

    /** 신용등급이 확인된 회사채는 등급표, 공식 무등급은 6점. 그 외(미확인·미조회)는 null. */
    private static Integer bondScore(ProductScoreEvidenceRow e) {
        if("RATED".equals(e.ratingStatus()) && e.ratingAgency()!=null && !e.ratingAgency().isBlank() && e.creditRating()!=null)
            return BOND_RATING_SCORE.get(e.creditRating().trim());
        if("OFFICIALLY_UNRATED".equals(e.ratingStatus()) && e.creditRating()==null) return 6;
        return null;
    }

    private static Classification rule(int score,String reason,Long evidenceId) {
        return new Classification(score,7-score,GRADE_PAYDAY_RULE,reason,evidenceId);
    }

    private static Classification unclassified() {
        return new Classification(null,null,null,"위험등급·종목·기준일·분류 근거 확인 필요",null);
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
            // #56(12/02): 입출금 통장은 생활비·여유금·대기금 구분 없이 모두 점수 분모에서 제외한다.
            // 예적금·증권 예수금·투자상품만 구성 점수에 들어간다. 잔액이 확인되지 않으면 점수를 보류한다.
            for(var account:data.bankAccounts()) {
                boolean known="KRW".equals(account.currencyCode())&&account.balanceAsOf()!=null
                        && account.balanceAsOf().isEqual(sourceAsOf)&&money(account.balance());
                if(!known) { complete=false; continue; }
                rows.add(new Position("bank-"+account.id(),account.balance(),null,true));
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

    /** 입금 재원이 현재 점수 계산에서 어디에 있었는지. 모르면 계산하지 않는다. */
    public enum TransferSource {
        /** 이미 1점 분류액(예적금·예수금)에 포함된 현금 */
        CLASSIFIED_CASH,
        /** 점수 분모에서 제외된 입출금 통장 잔액 */
        EXCLUDED_BANK_CASH
    }

    /** 검증된 기존 자산 안에서 현금만 이동하는 단독 시나리오. 총자산 신규 유입/매수 혼용 금지. */
    public Result hypotheticalTransfer(Result current,long transfer,Integer purchaseScore,TransferSource source) {
        if(current==null||current.classified()==null||current.unclassified()==null||current.excluded()==null
                || source==null || !money(transfer)||purchaseScore!=null&&(purchaseScore<1||purchaseScore>6))
            return aggregate(List.of(),false);
        Map<Integer,Long> bins=new LinkedHashMap<>();
        for(var b:current.distribution()) bins.put(b.score(),b.amount());
        long excluded=current.excluded();
        if (source==TransferSource.CLASSIFIED_CASH) {
            long cash=bins.getOrDefault(1,0L);
            if(transfer>cash)return aggregate(List.of(),false);
            bins.put(1,cash-transfer);
        } else {
            // 입출금 통장에서 증권 예수금으로 옮기면 제외액이 줄고 분류액이 늘어난다.
            if(transfer>excluded)return aggregate(List.of(),false);
            excluded-=transfer;
        }
        int destination=purchaseScore==null?1:purchaseScore;
        Long amount=sum(bins.getOrDefault(destination,0L),transfer);
        if(amount==null)return aggregate(List.of(),false);
        bins.put(destination,amount);
        List<Position> positions=new ArrayList<>();
        bins.forEach((k,v)->positions.add(new Position("bin-"+k,v,k,false)));
        positions.add(new Position("unclassified",current.unclassified(),null,false));
        positions.add(new Position("excluded",excluded,null,true));
        return aggregate(positions,true);
    }
}
