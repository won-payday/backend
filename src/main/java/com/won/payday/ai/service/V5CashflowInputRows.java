package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.strings;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.BankTransactionRow;
import com.won.payday.ai.service.LivingCashflowCalculator.Kind;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 검증된 Java 계산의 원천을 가명 wire 행으로 투영한다. 원금/금융 계산을 변경하지 않는다. */
final class V5CashflowInputRows {
    private V5CashflowInputRows() {}

    record InputRows(List<Map<String,Object>> cycles, List<Map<String,Object>> flows, List<Map<String,Object>> bills) {
        @Override public String toString() { return "CashflowInputRows[redacted]"; }
    }

    static InputRows project(FinancialSnapshot data, V5References refs, BankTransactionRow selected,
                             LocalDate next, List<Decision> decisions, V5CashflowProjection.Projection living,
                             List<Map<String,Object>> debtObligations, List<Map<String,Object>> recurringInvestment) {
        if (living.calculation().unresolved() || !living.selectedPrincipalOnly())
            throw new IllegalStateException("검증된 선택 원금 현금흐름 필요");
        var cycles = cycles(data, refs, selected, decisions);
        Map<Object,Map<String,Object>> obligations = new LinkedHashMap<>();
        for (var o : living.obligations()) obligations.put(o.get("obligation_ref"), o);
        for (var o : living.optionalSavings()) obligations.put(o.get("obligation_ref"), o);
        // 실제 대출 일정의 계약 납부일을 전망상의 보정 날짜보다 우선한다.
        for (var o : debtObligations) if ("LOAN".equals(o.get("kind"))) obligations.put(o.get("obligation_ref"), o);
        List<Map<String,Object>> flows = new ArrayList<>(), bills = new ArrayList<>();
        Set<Object> seen = new HashSet<>();
        int nextDay = refs.day(next);
        for (var f : living.normalizedFlows()) {
            if (f.kind() == Kind.CONFIRMED_INFLOW) continue;
            var o = obligations.get(f.ref());
            Object due = o == null ? refs.day(f.day()) : o.get("due_day");
            if (due instanceof Number n && n.longValue() >= nextDay) continue;
            if (!seen.add(f.ref())) throw new IllegalStateException("예정 원천 중복");
            if (f.kind() == Kind.CARD) {
                if (o == null) throw new IllegalStateException("검증된 카드 의무 누락");
                bills.add(card(data, refs, o, f));
                continue;
            }
            Object amount = o == null ? f.newRequiredKrw() : o.get("new_required_krw");
            var evidence = o == null ? f.evidenceIds() : strings(o.get("evidence_ids"));
            flows.add(row("flow_ref",f.ref(),"account_ref",f.accountRef(),"day",due,
                    "amount_krw",amount,"direction","OUT","obligation_ref",o == null ? null : o.get("obligation_ref"),
                    "certainty",o == null ? f.certainty() : o.get("certainty"),"evidence_refs",evidence));
        }
        for (var option : recurringInvestment) {
            String id = (String) option.get("option_id");
            String prefix = AnalysisCandidateVerifier.SCHEDULED_SECURITIES_PREFIX;
            if (!id.startsWith(prefix)) throw new IllegalStateException("정기이체 원천 누락");
            String ref = id.substring(prefix.length());
            if (!refs.refsOf("flow").contains(ref) || !seen.add(ref)) throw new IllegalStateException("정기이체 중복");
            flows.add(row("flow_ref",ref,"account_ref",option.get("account_ref"),"day",option.get("execution_day"),
                    "amount_krw",option.get("new_allocation_krw"),"direction","OUT","obligation_ref",null,
                    "certainty",option.get("certainty"),"evidence_refs",strings(option.get("evidence_ids"))));
        }
        return new InputRows(cycles, List.copyOf(flows), List.copyOf(bills));
    }

    private static List<Map<String,Object>> cycles(FinancialSnapshot data, V5References refs,
                                                    BankTransactionRow selected, List<Decision> decisions) {
        var salaries = data.bankTransactions().stream().filter(V5ReservationProjection::isSalary)
                .filter(t -> Objects.equals(t.accountId(), selected.accountId()))
                .sorted(Comparator.comparing(BankTransactionRow::transDate)).toList();
        if (salaries.size() < 4 || !Objects.equals(salaries.getLast().id(),selected.id()))
            throw new IllegalStateException("완료 급여 주기 원천 불일치");
        var boundaries = salaries.subList(salaries.size()-4, salaries.size());
        Map<Long,BankTransactionRow> bank = new LinkedHashMap<>();
        data.bankTransactions().forEach(t -> bank.put(t.id(),t));
        var usages = new LinkedHashMap<Long,FinancialSnapshot.CardUsageRow>();
        data.cardUsages().forEach(t -> usages.put(t.id(),t));
        var cards = new LinkedHashMap<Long,FinancialSnapshot.CardRow>();
        data.cards().forEach(t -> cards.put(t.id(),t));
        List<Map<String,Object>> result = new ArrayList<>();
        for (int i=0;i<3;i++) {
            var start = boundaries.get(i);
            var end = boundaries.get(i+1).transDate();
            if (!end.isAfter(start.transDate())) throw new IllegalStateException("완료 급여 주기 날짜 오류");
            List<Map<String,Object>> transactions = new ArrayList<>();
            for (var d : decisions) {
                if (d.day().isBefore(start.transDate()) || !d.day().isBefore(end)) continue;
                String kind, direction, account, original, ref;
                Long value;
                if (d.ref().source() == Source.BANK) {
                    var t = Objects.requireNonNull(bank.get(d.ref().id()));
                    if (!Objects.equals(t.accountId(),d.scopeId()) || !Objects.equals(t.transDate(),d.day()))
                        throw new IllegalStateException("은행 거래 분류 원천 불일치");
                    direction=t.direction();
                    // 월급 외 일반 입금(만기 지급 포함)은 역사 내역에도 전달하지 않는다.
                    // 확인된 원거래 환불은 소비 중복 제거를 위해 유지한다.
                    if ("IN".equals(direction) && !d.salaryEligible()
                            && (t.reversalOfId()==null || d.status()!=ClassificationStatus.CONFIRMED)) continue;
                    kind="transaction"; account=refs.ref("bank",t.accountId());
                    original=refs.ref(kind,t.reversalOfId()); value=t.amount();
                } else {
                    var t=Objects.requireNonNull(usages.get(d.ref().id()));
                    var c=Objects.requireNonNull(cards.get(t.cardId()));
                    if (!Objects.equals(t.cardId(),d.scopeId())) throw new IllegalStateException("카드 거래 소유권 불일치");
                    kind="card-usage"; direction=t.reversalOfId()==null?"OUT":"IN";
                    Long accountId="DEBIT".equals(c.cardType())?c.checkAccountId():c.settlementAccountId();
                    account=data.bankAccounts().stream().anyMatch(a -> Objects.equals(a.id(),accountId))
                            ?refs.ref("bank",accountId):null;
                    original=refs.ref(kind,t.reversalOfId()); value=t.amount();
                }
                if (!Set.of("IN","OUT").contains(direction) || value==null || value<0)
                    throw new IllegalStateException("검증 거래 금액 또는 방향 오류");
                ref=refs.ref(kind,d.ref().id());
                String group=duplicateGroup(data,refs,d);
                var ev=evidence(refs,ref,d.ref().source()==Source.BANK?"MOCK_BANK":"MOCK_CARD",refs.day(d.day()),
                        d.status()==ClassificationStatus.CONFIRMED?"confirmed":"unknown","검증 거래 분류");
                transactions.add(row("transaction_ref",ref,"account_ref",account,"day",refs.day(d.day()),
                        "direction",direction,"amount_krw",value,"category",category(d.category()),
                        "consumption_included",d.consumptionIncluded(),
                        "cashflow_included",d.accountMovementKrw()==null?null:d.accountMovementKrw()!=0,
                        "original_transaction_ref",original,"duplicate_group",group,"evidence_refs",ev));
            }
            transactions.sort(Comparator.comparingLong(t -> ((Number)t.get("day")).longValue()));
            result.add(row("cycle_ref",refs.ref("transaction",start.id()),"start_day",refs.day(start.transDate()),
                    "end_day",refs.day(end),"transactions",List.copyOf(transactions)));
        }
        return List.copyOf(result);
    }

    private static String duplicateGroup(FinancialSnapshot data,V5References refs,Decision d) {
        if (d.status()!=ClassificationStatus.CONFIRMED) return null;
        Set<String> groups=new HashSet<>();
        for (var m:data.transactionMatches()) {
            if (!"CONFIRMED".equals(m.matchStatus())) continue;
            boolean bank=d.ref().source()==Source.BANK, card=d.ref().source()==Source.CARD;
            long id=d.ref().id();
            if ("INTERNAL_TRANSFER".equals(m.matchType()) && bank && d.category()==TransactionCategory.TRANSFER_DUPLICATE
                    && (Objects.equals(m.bankTransactionId(),id)||Objects.equals(m.otherBankTransactionId(),id)))
                groups.add(refs.ref("match",m.id()));
            if ("DEBIT_CARD".equals(m.matchType()) && (bank && d.category()==TransactionCategory.TRANSFER_DUPLICATE
                    && Objects.equals(m.bankTransactionId(),id)||card && Objects.equals(m.cardUsageId(),id)))
                groups.add(refs.ref("match",m.id()));
            if ("CARD_SETTLEMENT".equals(m.matchType()) && bank && d.category()==TransactionCategory.TRANSFER_DUPLICATE
                    && Objects.equals(m.bankTransactionId(),id) && m.cardBillId()!=null)
                groups.add(refs.ref("bill",m.cardBillId()));
        }
        if(d.ref().source()==Source.CARD) for(var line:data.cardBillLines())
            if("MATCHED".equals(line.matchStatus()) && Objects.equals(line.cardUsageId(),d.ref().id()) && line.billId()!=null)
                groups.add(refs.ref("bill",line.billId()));
        return groups.size()==1?groups.iterator().next():null;
    }

    private static String category(TransactionCategory value) {
        return switch(value) {
            case FIXED_SAVING -> "FIXED_SAVING_INVESTMENT";
            case VARIABLE_INCLUDED -> "VARIABLE_LIVING";
            case OTHER_INCOME -> "VARIABLE_EXCLUDED";
            default -> value.name();
        };
    }

    private static Map<String,Object> card(FinancialSnapshot data,V5References refs,Map<String,Object> obligation,
                                          LivingCashflowCalculator.Flow f) {
        Object target=obligation.get("target_ref");
        var bills=data.cardBills().stream().filter(b -> Objects.equals(target,refs.ref("bill",b.id()))).toList();
        if(bills.size()==1) {
            var b=bills.getFirst();
            return row("bill_ref",target,"account_ref",f.accountRef(),"due_day",refs.day(b.paymentDueDate()),
                    "confirmed_amount_krw",b.confirmedAmount(),"unpaid_amount_krw",b.unpaidAmount(),
                    "unpaid_in_confirmed",b.unpaidInConfirmedAmount(),"paid_amount_krw",b.paidAmount(),
                    "unbilled_amount_krw",null,"unbilled_expected_day",null,"evidence_refs",f.evidenceIds());
        }
        var usages=data.cardUsages().stream().filter(u -> Objects.equals(target,refs.ref("card-usage",u.id()))).toList();
        if(usages.size()!=1) throw new IllegalStateException("청구/미청구 원천 불일치");
        var u=usages.getFirst();
        return row("bill_ref",target,"account_ref",f.accountRef(),"due_day",null,"confirmed_amount_krw",null,
                "unpaid_amount_krw",null,"unpaid_in_confirmed",null,"paid_amount_krw",null,
                "unbilled_amount_krw",u.unbilledAmount(),"unbilled_expected_day",refs.day(u.expectedPaymentDate()),
                "evidence_refs",f.evidenceIds());
    }

    private static List<String> evidence(V5References refs,String ref,String type,Integer day,String certainty,String summary) {
        String id="ev-"+ref;
        return refs.evidenceIds().contains(id)?List.of(id):refs.evidence(ref,type,day,certainty,summary);
    }
}
