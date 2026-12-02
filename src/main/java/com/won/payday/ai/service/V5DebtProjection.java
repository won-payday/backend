package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.*;
import com.won.payday.ai.service.DebtRepaymentCalculator.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import static com.won.payday.ai.service.V5ReservationProjection.row;
import static com.won.payday.ai.service.DebtRepaymentCalculator.money;
import static com.won.payday.ai.service.DebtRepaymentCalculator.sum;

/** 고객 소유 스냅샷과 #20의 의무/기존재원 검산 결과를 공통 분석 입력으로 투영한다. */
@Component
@RequiredArgsConstructor
public class V5DebtProjection {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final V5RequestAssembler assembler;
    private final V5JsonSchemaValidator schema;
    private final DebtRepaymentCalculator calculator = new DebtRepaymentCalculator();

    public record Projection(Map<String,Object> debt, Lookup lookup, Long mandatoryNewKrw,
                             List<Map<String,Object>> obligations, List<Map<String,Object>> unknowns,
                             List<Quote> quotes) {
        @Override public String toString() { return "DebtProjection[redacted]"; }
    }

    public Projection project(V5RequestAssembler.Scope scope, FinancialSnapshot data, V5References refs,
                              LocalDate nextPayday, V5CashflowProjection.Projection cashflow) {
        assembler.registerSources(scope, data, refs);
        LocalDate today = scope.asOf().atZoneSameInstant(SEOUL).toLocalDate();
        if (nextPayday == null || !nextPayday.isAfter(today))
            throw new IllegalArgumentException("대출 납부 비교 기간 확인 필요");
        Lookup lookup = calculator.lookup(data.lookupStatus("LOAN").name(), data.loans().size());
        if (lookup != Lookup.AVAILABLE) {
            var unknowns = lookup == Lookup.UNKNOWN_NEEDS_CONFIRMATION
                    ? List.of(row("ref", "debt-lookup", "reason", "대출 조회 실패 또는 미연결: 미보유로 처리하지 않음",
                            "evidence_ids", List.of())) : List.<Map<String,Object>>of();
            return new Projection(row("contracts", List.of(), "quotes", List.of(), "completed_repayments", List.of()),
                    lookup, lookup == Lookup.NOT_APPLICABLE_ALLOWED ? 0L : null, List.of(), unknowns, List.of());
        }
        Objects.requireNonNull(cashflow);
        List<Map<String,Object>> contracts = new ArrayList<>(), quoteRows = new ArrayList<>(),
                repayments = new ArrayList<>(), obligations = new ArrayList<>(), unknowns = new ArrayList<>();
        List<Quote> quotes = new ArrayList<>();
        Long mandatory = 0L;
        Set<String> seen = new HashSet<>();
        Set<Long> reversed = new HashSet<>();
        data.loanRepayments().stream().filter(r -> "COMPLETED".equals(r.status()) && r.reversalOfId() != null)
                .forEach(r -> reversed.add(r.reversalOfId()));
        for (var loan : data.loans()) {
            if ("CLOSED".equals(loan.status()) && Long.valueOf(0).equals(loan.remainingPrincipal())
                    && Long.valueOf(0).equals(loan.overdueAmount())) continue;
            String loanRef = refs.ref("loan", loan.id());
            var loanEv = refs.evidence(loanRef, "MOCK_BANK", refs.day(loan.balanceAsOf()), "conditional", "고객 모의 대출 계약");
            var term = data.productTerms().stream().filter(t -> Objects.equals(t.id(),loan.appliedTermsId())
                    && Objects.equals(t.productId(),loan.productId()) && t.productId()!=null).findFirst().orElse(null);
            LocalDate contractDate = loan.renewedAt() == null ? loan.originalLoanDate() : loan.renewedAt();
            boolean termsLinked = term != null && contractDate != null && term.effectiveFrom()!=null
                    && !contractDate.isBefore(term.effectiveFrom())
                    && (term.effectiveTo()==null || !contractDate.isAfter(term.effectiveTo()));
            var termEv = termsLinked ? refs.evidence(refs.ref("terms",term.id()), "MOCK_BANK",
                    refs.day(term.effectiveFrom()), "conditional", "고객 적용 약정 연결; 실제 효력 미확인") : List.<String>of();
            var account = data.bankAccounts().stream().filter(a -> Objects.equals(a.id(),loan.repayAccountId())).findFirst().orElse(null);
            String accountRef = account == null ? null : refs.ref("bank",account.id());
            boolean accountKnown = account != null && "KRW".equals(account.currencyCode())
                    && Boolean.FALSE.equals(account.isMinus()) && account.balanceAsOf()!=null
                    && account.balanceAsOf().isEqual(scope.asOf()) && money(account.withdrawableAmount());
            boolean contractKnown = "ACTIVE".equals(loan.status()) && loan.balanceAsOf()!=null
                    && loan.balanceAsOf().isEqual(scope.asOf()) && money(loan.remainingPrincipal()) && termsLinked;
            Long overdueParts = sum(loan.overduePrincipal(),loan.overdueInterest(),loan.overdueFee());
            boolean overdueKnown = money(loan.overdueAmount())
                    && (loan.overdueAmount()==0L ? overdueParts==null || overdueParts==0L
                        : Objects.equals(overdueParts,loan.overdueAmount()) && Boolean.TRUE.equals(loan.overdueInScheduledAmount()));
            if (!contractKnown || !accountKnown || !overdueKnown) {
                unknowns.add(row("ref",loanRef,"reason","대출 약정·출금계좌·미납 포함 관계 확인 필요","evidence_ids",loanEv));
                mandatory = null;
            }
            List<Map<String,Object>> scheduled = new ArrayList<>();
            var dueSchedules = data.loanSchedules().stream().filter(s -> Objects.equals(s.loanId(),loan.id())
                    && (s.dueDate()==null || s.dueDate().isBefore(nextPayday)) && !"PAID".equals(s.status())).toList();
            if (loan.nextInterestRepayDate()!=null && loan.nextInterestRepayDate().isBefore(nextPayday)
                    && dueSchedules.isEmpty()) {
                unknowns.add(row("ref",loanRef,"reason","다음 이자 납부 일정의 근거 확인 필요","evidence_ids",loanEv));
                mandatory = null;
            }
            for (var schedule : dueSchedules) {
                String scheduleRef = refs.ref("loan-schedule",schedule.id());
                var scheduleEv = refs.evidence(scheduleRef, "MOCK_BANK", refs.day(schedule.asOf()), "conditional", "모의 대출 납부 일정");
                var flows = data.plannedCashflows().stream().filter(f -> Objects.equals(f.loanScheduleId(),schedule.id())
                        && !"CANCELLED".equals(f.status())).toList();
                var flow = flows.size()==1 ? flows.getFirst() : null;
                String flowRef = flow==null ? null : refs.ref("flow",flow.id());
                var matches = cashflow.obligations().stream().filter(o -> Objects.equals(flowRef,o.get("obligation_ref"))
                        && "LOAN".equals(o.get("kind"))).toList();
                var source = matches.size()==1 ? matches.getFirst() : null;
                Long required = sum(schedule.principalDue(),schedule.interestDue(),schedule.otherDue());
                var paidRows = data.loanRepayments().stream().filter(r -> Objects.equals(r.loanId(),loan.id())
                        && Objects.equals(r.scheduleId(),schedule.id())).toList();
                Long paid = 0L;
                for (var r : paidRows) {
                    if ("CANCELLED".equals(r.status()) || reversed.contains(r.id())) continue;
                    if (!"COMPLETED".equals(r.status()) || r.reversalOfId()!=null || r.transDate()==null
                            || r.transDate().isAfter(today)) { paid = null; break; }
                    paid = sum(paid,r.amount());
                }
                Long existing = source==null ? null : number(source.get("existing_funded_krw"));
                Long newRequired = calculator.newRequired(required,paid,existing);
                boolean verified = contractKnown && accountKnown && overdueKnown && schedule.asOf()!=null
                        && !schedule.asOf().isAfter(scope.asOf()) && schedule.dueDate()!=null
                        && Set.of("MOCK","CUSTOMER_CONFIRMED").contains(schedule.sourceType())
                        && Set.of("SCHEDULED","PARTIALLY_PAID","OVERDUE").contains(schedule.status())
                        && flow!=null && "OUT".equals(flow.direction()) && Objects.equals(flow.paymentAccountId(),loan.repayAccountId())
                        && flow.expectedProcessingDate()!=null && flow.expectedProcessingDate().isBefore(nextPayday)
                        && source!=null && newRequired!=null
                        && Objects.equals(required,number(source.get("required_krw")))
                        && Objects.equals(paid,number(source.get("paid_krw")))
                        && Objects.equals(newRequired,number(source.get("new_required_krw")))
                        && !"unknown".equals(source.get("certainty")) && seen.add(flowRef);
                if (!verified) {
                    mandatory = null;
                    unknowns.add(row("ref",scheduleRef,"reason","납부액·완료 거래·기존 확보금 또는 현금흐름 연결 미확인",
                            "evidence_ids",scheduleEv));
                } else mandatory = sum(mandatory,newRequired);
                // 동일 flow 참조로 #20 의무를 보강한다. 이 목록을 #20 합계에 다시 더하지 않는다.
                List<String> evidence = new ArrayList<>(scheduleEv);
                if (source!=null && source.get("evidence_ids") instanceof List<?> ids)
                    for (Object id : ids) if (id instanceof String v) evidence.add(v);
                var obligation = row("obligation_ref",flowRef==null?scheduleRef:flowRef,"kind","LOAN",
                        "account_ref",accountRef,"target_ref",loanRef,
                        "due_day",refs.day(flow==null?schedule.dueDate():flow.expectedProcessingDate()),
                        "required_krw",required,"paid_krw",verified?paid:null,"existing_funded_krw",verified?existing:null,
                        "new_required_krw",verified?newRequired:null,"certainty",verified?source.get("certainty"):"unknown",
                        "evidence_refs",evidence.stream().distinct().toList());
                scheduled.add(obligation);
                var wire = new LinkedHashMap<>(obligation);
                wire.put("evidence_ids",wire.remove("evidence_refs"));
                obligations.add(wire);
            }
            Long exemption = calculator.remainingExemption(loan.exemptionLimitTotal(),loan.exemptionLimitUsed(),
                    loan.exemptionRemainingAmount());
            if ("UNKNOWN".equals(loan.exemptionRuleStatus())) exemption = null;
            contracts.add(row("loan_ref",loanRef,"product_ref",termsLinked?refs.ref("product",loan.productId()):null,
                    "terms_ref",termsLinked?refs.ref("terms",term.id()):null,"payment_account_ref",accountRef,
                    "remaining_principal_krw",loan.remainingPrincipal(),"original_principal_krw",loan.originalLoanAmount(),
                    "contract_rate",loan.interestRate(),"rate_type",loan.interestRateType(),
                    "rate_from_day",refs.day(loan.interestRateEffectiveFrom()),"rate_to_day",refs.day(loan.interestRateEffectiveTo()),
                    "origination_day",refs.day(loan.originalLoanDate()),"renewal_day",refs.day(loan.renewedAt()),
                    "maturity_day",refs.day(loan.maturityDate()),"repayment_method",loan.repaymentMethod(),
                    "contract_change_type",loan.contractEventType(),"overdue_principal_krw",loan.overduePrincipal(),
                    "overdue_interest_krw",loan.overdueInterest(),"overdue_fee_krw",loan.overdueFee(),
                    "overdue_in_scheduled",loan.overdueInScheduledAmount(),"partial_allowed",loan.partialRepaymentAllowed(),
                    "min_partial_krw",loan.minimumPartialRepayment(),"max_partial_krw",loan.maximumPartialRepayment(),
                    "fee_rate",loan.prepaymentFeeRate(),"fee_exemption_limit_krw",loan.exemptionLimitTotal(),
                    "fee_exemption_used_krw",loan.exemptionLimitUsed(),"fee_exemption_remaining_krw",exemption,
                    "next_exemption_day",refs.day(loan.nextExemptionDate()),"terms_evidence_refs",termEv,
                    "scheduled_obligations",scheduled));
            for (var r : data.loanRepayments()) {
                if (!Objects.equals(r.loanId(),loan.id()) || !"COMPLETED".equals(r.status()) || reversed.contains(r.id())
                        || r.reversalOfId()!=null || r.transDate()==null || r.transDate().isAfter(today) || !money(r.amount())) continue;
                String ref = refs.ref("repayment",r.id());
                var ev = refs.evidence(ref,"MOCK_BANK",refs.day(r.transDate()),"confirmed","모의 완료 대출 상환 실적");
                repayments.add(row("transaction_ref",ref,"loan_ref",loanRef,"day",refs.day(r.transDate()),
                        "paid_krw",r.amount(),"evidence_refs",ev));
            }
            for (var q : data.loanRepaymentQuotes()) {
                if (!Objects.equals(q.loanId(),loan.id()) || q.quoteAsOf()==null || q.quoteAsOf().isAfter(scope.asOf())
                        || !"MOCK_BANK".equals(q.quoteSource()) || q.executionDate()==null
                        || !DebtRepaymentCalculator.positive(q.principalAmount())) continue;
                String quoteRef = refs.ref("quote",q.id());
                Quote quote = new Quote(quoteRef,loanRef,q.executionDate(),q.principalAmount(),q.prepaymentFeeAmount(),
                        q.accruedInterestAmount(),q.settlementInterestAmount(),q.otherSettlementAmount(),q.totalDebitAmount(),
                        q.comparisonEndDate(),q.comparisonInterestAmount(),q.quoteAsOf(),q.quoteValidUntil(),q.quoteSource(),q.verificationStatus());
                quotes.add(quote);
                var assessed = calculator.assess(List.of(quote),loanRef,quote.executionDate(),quote.principal(),scope.asOf(),
                        DebtRepaymentCalculator.MAX_KRW,DebtRepaymentCalculator.MAX_KRW);
                String certainty = Boolean.TRUE.equals(assessed.feasible()) ? "conditional" : "unknown";
                var ev = refs.evidence(quoteRef,"MOCK_BANK",refs.day(q.quoteAsOf()),certainty,"날짜·원금별 모의 상환 견적");
                quoteRows.add(row("quote_ref",quoteRef,"loan_ref",loanRef,"principal_krw",quote.principal(),
                        "fee_krw",quote.fee(),"settlement_interest_krw",quote.settlementInterest(),"other_cost_krw",quote.otherCost(),
                        "total_debit_krw",assessed.totalDebit(),"execution_day",refs.day(quote.executionDate()),
                        "as_of_day",refs.day(quote.asOf()),"valid_until_day",refs.day(quote.validUntil()),
                        "source","MOCK_BANK","certainty",certainty,"evidence_refs",ev));
            }
        }
        return new Projection(row("contracts",contracts,"quotes",quoteRows,"completed_repayments",repayments),
                lookup,mandatory,List.copyOf(obligations),List.copyOf(unknowns),List.copyOf(quotes));
    }

    /**
     * #21에서 동일 버전의 검증된 선택 예산과 실행일 출금 가능액으로 호출한다.
     * 정확한 견적이 없거나 부분상환 한도/약정/의무가 불명확하면 후보를 확정하지 않는다.
     */
    public Map<String,Object> quoteCalculation(V5RequestAssembler.Scope scope, FinancialSnapshot data, V5References refs,
                                               Projection projection, Map<String,Object> context, String requestId,
                                               String loanRef, LocalDate date, long principal, Long optionalBudget,
                                               Long availableCash) {
        assembler.registerSources(scope,data,refs);
        schema.validate("internal/context",context);
        if (!scope.runId().toString().equals(context.get("run_id"))
                || !Objects.equals(scope.dataVersion(),number(context.get("data_version"))))
            throw new IllegalArgumentException("계산 자료 버전 불일치");
        var loan = data.loans().stream().filter(l -> Objects.equals(loanRef,refs.ref("loan",l.id()))).findFirst().orElse(null);
        if (loan==null) throw new IllegalArgumentException("고객 소유 대출 참조 없음");
        Assessment assessed = calculator.assess(projection.quotes(),loanRef,date,principal,scope.asOf(),optionalBudget,availableCash);
        List<String> evidence = assessed.quote()==null ? List.of() : List.of("ev-"+assessed.quote().ref());
        if (!refs.evidenceIds().containsAll(evidence)) throw new IllegalStateException("견적 근거 불일치");
        String calculationId = "calc-"+UUID.randomUUID();
        boolean permitted = projection.lookup()==Lookup.AVAILABLE && projection.mandatoryNewKrw()!=null
                && projection.unknowns().isEmpty() && "ACTIVE".equals(loan.status())
                && Boolean.TRUE.equals(loan.partialRepaymentAllowed())
                && money(loan.minimumPartialRepayment()) && money(loan.maximumPartialRepayment())
                && money(loan.remainingPrincipal()) && principal>=loan.minimumPartialRepayment()
                && principal<=loan.maximumPartialRepayment() && principal<=loan.remainingPrincipal()
                && date!=null && loan.maturityDate()!=null && !date.isAfter(loan.maturityDate())
                && date.equals(scope.asOf().atZoneSameInstant(SEOUL).toLocalDate());
        // 대출 수치 검산 성공과 후보/실행 허용은 다르다. 금액은 정확한 견적만, 미래 후보는 재확인 조건부.
        String status = Boolean.FALSE.equals(assessed.feasible()) ?
                (assessed.status()==QuoteStatus.INFEASIBLE ? "REJECTED" : "UNKNOWN")
                : Boolean.TRUE.equals(assessed.feasible()) ? "CONDITIONAL" : "UNKNOWN";
        List<Map<String,Object>> blockers = "CONDITIONAL".equals(status) && permitted ? List.of()
                : List.of(row("code",assessed.status().name(),"message","견적·납부 의무·약정·가용액 또는 실행일 조건 재확인 필요",
                        "evidence_refs",evidence));
        var result = row("request_id",requestId,"calculation_id",calculationId,"context",context,
                "status",status,"amount_krw",assessed.totalDebit(),"effects",List.of(),
                "option",null,"forecast",null,"asset_score",null,"blockers",blockers,"evidence_refs",evidence);
        schema.validate("internal/calculation-result",result);
        return result;
    }

    private static Long number(Object value) {
        if (!(value instanceof Number n)) return null;
        try { return new BigDecimal(n.toString()).longValueExact(); }
        catch (ArithmeticException e) { return null; }
    }
}
