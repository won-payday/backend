package com.won.payday.mydata.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.mydata.dto.MydataDtos.PayrollRecommendation;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.mydata.service.MockSourceReplay.Proof;
import com.won.payday.payday.service.PayrollCalendar;
import com.won.payday.payday.service.CompanyMatchToken;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.repository.TransactionMatchRepository;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 조회 전용 최초 설정 추천. 기존 급여 설정·입금 판정·금융 분석을 변경하지 않는다. */
@Component
@RequiredArgsConstructor
public class PayrollRecommendationReader {
    private static final ZoneId SEOUL=ZoneId.of("Asia/Seoul");
    private final BankTransactionRepository transactions;
    private final TransactionMatchRepository matches;

    public PayrollRecommendation read(long owner,List<BankAccount> verifiedAccounts,Map<String,Proof> proofs) {
        var proof=proofs.get(Scope.BANK_TRANSACTION.key);
        if(proof==null||!proof.complete()||proof.result().asOf()==null) return null;
        var asOf=OffsetDateTime.parse(proof.result().asOf());
        var today=asOf.atZoneSameInstant(SEOUL).toLocalDate();
        var accounts=verifiedAccounts.stream().filter(a->eligible(a,owner)).toList();
        var rows=transactions.findAllOwnedByUserId(owner);
        // 조회 증빙에 속하지 않은 원천이나 취소·매칭 관계는 추천에 사용하지 않는다.
        if(rows.stream().anyMatch(t->!proof.evidenceIds().contains(t.getSyncId()))) return null;
        Set<Long> excluded=new HashSet<>();
        rows.forEach(t->{if(t.getReversalOfId()!=null){excluded.add(t.getId());excluded.add(t.getReversalOfId());}});
        matches.findAllOwnedByUserId(owner).forEach(m->{
            excluded.add(m.getBankTransactionId());
            if(m.getOtherBankTransactionId()!=null) excluded.add(m.getOtherBankTransactionId());
        });
        var accountById=new HashMap<Long,BankAccount>();
        accounts.forEach(a->accountById.put(a.getId(),a));
        var observations=rows.stream().filter(t->accountById.containsKey(t.getAccountId())
                && !excluded.contains(t.getId()) && t.getDirection()==TransactionDirection.IN
                && t.getCategory()==TransactionCategory.SALARY && t.getClassificationStatus()==ClassificationStatus.CONFIRMED
                && t.getDedupStatus()==DedupStatus.CONFIRMED && t.getAmount()!=null && t.getAmount()>0
                && t.getTransDate()!=null && !t.getTransDate().isAfter(today)
                && !t.getTransDate().isBefore(today.minusMonths(4))
                && (t.getTransAt()==null||(!t.getTransAt().isAfter(asOf)
                    && t.getTransAt().atZoneSameInstant(SEOUL).toLocalDate().equals(t.getTransDate()))))
                .map(t->new Observation(accountById.get(t.getAccountId()).getSourceAccountKey(),
                        t.getTransDate(),t.getMemoMasked(),t.getCounterpartyToken())).toList();
        return infer(observations,today);
    }

    private static boolean eligible(BankAccount a,long owner) {
        return Objects.equals(a.getUserId(),owner)&&"0010001".equals(a.getInstitutionCode())
                && "DEMAND_DEPOSIT".equals(a.getAccountType())&&"ACTIVE".equals(a.getAccountStatus())
                && Boolean.FALSE.equals(a.getIsMinus())&&"KRW".equals(a.getCurrencyCode())
                && a.getSourceAccountKey()!=null&&!a.getSourceAccountKey().isBlank();
    }

    record Observation(String accountRef,LocalDate date,String maskedMemo,String counterpartyToken) {}

    static PayrollRecommendation infer(List<Observation> observations,LocalDate today) {
        if(observations.size()<3||observations.stream().map(Observation::accountRef).distinct().count()!=1)
            return null;
        var ref=observations.getFirst().accountRef();
        var dates=observations.stream().map(Observation::date).sorted().toList();
        if(dates.stream().distinct().count()!=dates.size()||dates.getLast().isBefore(today.minusMonths(2))) return null;
        // 월별 입금일을 단순 최빈값으로 결정하지 않는다. 모든 관측치에 대응하는 명목 급여 회차를 비교한다.
        List<Integer> candidates=new ArrayList<>();
        for(int day=1;day<=31;day++) {
            final int candidate=day;
            List<YearMonth> cycles=new ArrayList<>();
            for(LocalDate date:dates) {
                var month=YearMonth.from(date);
                var matching=List.of(month,month.plusMonths(1)).stream()
                        .filter(m->PayrollCalendar.expectedPayday(m,candidate).filter(date::equals).isPresent()).toList();
                if(matching.size()!=1) break;
                cycles.add(matching.getFirst());
            }
            if(cycles.size()==dates.size()&&consecutive(cycles)) candidates.add(day);
        }
        var observedMonths=dates.stream().map(YearMonth::from).distinct().toList();
        // 회차 추론도 연속된 실제 관측월도 확인되지 않으면 반복 급여라는 추천 자체를 보류한다.
        if(candidates.isEmpty()&&(observedMonths.size()!=dates.size()||!consecutive(observedMonths))) return null;
        Integer payday=candidates.size()==1?candidates.getFirst():null;
        String label=verifiedEmployer(observations.getFirst());
        String employer=label!=null&&observations.stream()
                .allMatch(o->label.equals(verifiedEmployer(o)))?label:null;
        return new PayrollRecommendation(ref,employer,payday,dates.size());
    }

    // 모의 기관의 명시적 마스킹 급여처 표기와 해당 원천 토큰이 일치할 때만 제공한다.
    // 실기관 연동 시 독립된 검증된 표시 필드로 교체. 자유 메모/토큰 자체는 반환하지 않는다.
    private static String verifiedEmployer(Observation o) {
        String memo=o.maskedMemo();
        if(memo==null||!memo.startsWith("급여: ")||o.counterpartyToken()==null) return null;
        String label=memo.substring("급여: ".length()).strip();
        if(label.isEmpty()||label.length()>100||!label.matches("[가-힣a-zA-Z0-9][가-힣a-zA-Z0-9 .()&-]*")) return null;
        return CompanyMatchToken.of(label).equals(o.counterpartyToken())?label:null;
    }

    private static boolean consecutive(List<YearMonth> cycles) {
        for(int i=1;i<cycles.size();i++) if(!cycles.get(i-1).plusMonths(1).equals(cycles.get(i))) return false;
        return true;
    }
}
