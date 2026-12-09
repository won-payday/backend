package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.FinanceSyncRow;
import com.won.payday.ai.dto.FinancialSnapshot.LoanRow;
import com.won.payday.ai.dto.FinancialSnapshot.PlannedCashflowRow;
import com.won.payday.ai.service.DebtRepaymentCalculator.Assessment;
import com.won.payday.ai.service.DebtRepaymentCalculator.Lookup;
import com.won.payday.ai.service.DebtRepaymentCalculator.Quote;
import com.won.payday.ai.service.DebtRepaymentCalculator.QuoteStatus;
import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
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

    public record Projection(V5RequestAssembler.Scope scope, LocalDate nextPayday,
                             Map<String,Object> debt, Lookup lookup, Long mandatoryNewKrw, Long optionalBudgetCap,
                             List<Map<String,Object>> obligations, List<Map<String,Object>> unknowns,
                             List<Quote> quotes, Map<String,Long> accountBudgetCaps, OffsetDateTime quoteObservedAt) {
        public Projection(V5RequestAssembler.Scope scope, LocalDate nextPayday, Map<String,Object> debt,
                          Lookup lookup, Long mandatoryNewKrw, Long optionalBudgetCap,
                          List<Map<String,Object>> obligations, List<Map<String,Object>> unknowns,
                          List<Quote> quotes, Map<String,Long> accountBudgetCaps) {
            this(scope,nextPayday,debt,lookup,mandatoryNewKrw,optionalBudgetCap,obligations,unknowns,quotes,accountBudgetCaps,scope.asOf());
        }
        @Override public String toString() { return "DebtProjection[redacted]"; }
    }

    public Projection project(V5RequestAssembler.Scope scope, FinancialSnapshot data, V5References refs,
                              LocalDate nextPayday, V5CashflowProjection.Projection cashflow) {
        return project(scope,data,refs,nextPayday,cashflow,scope.asOf());
    }

    /** 원천/비교 기준일은 그대로 유지하고 견적 유효성만 실제 관측 시각에 대조한다. */
    Projection project(V5RequestAssembler.Scope scope, FinancialSnapshot data, V5References refs,
                       LocalDate nextPayday, V5CashflowProjection.Projection cashflow, OffsetDateTime quoteObservedAt) {
        return project(scope,data,refs,nextPayday,cashflow,quoteObservedAt,true);
    }

    /** 카드 노출 진단에는 약정 납부 검증만 필요하다. 추가 상환 견적/효과를 선계산하지 않는다. */
    Projection projectMandatory(V5RequestAssembler.Scope scope, FinancialSnapshot data, V5References refs,
                       LocalDate nextPayday, V5CashflowProjection.Projection cashflow, OffsetDateTime observedAt) {
        return project(scope,data,refs,nextPayday,cashflow,observedAt,false);
    }

    private Projection project(V5RequestAssembler.Scope scope, FinancialSnapshot data, V5References refs,
                       LocalDate nextPayday, V5CashflowProjection.Projection cashflow, OffsetDateTime quoteObservedAt,
                       boolean includeQuotes) {
        if (quoteObservedAt == null || quoteObservedAt.isBefore(scope.asOf()))
            throw new IllegalStateException("견적 관측 시각 불일치");
        assembler.registerSources(scope, data, refs);
        LocalDate today = scope.asOf().atZoneSameInstant(SEOUL).toLocalDate();
        if (nextPayday == null || !nextPayday.isAfter(today))
            throw new IllegalStateException("대출 납부 비교 기간 확인 필요");
        Lookup lookup = calculator.lookup(verifiedLoanLookupStatus(data).name(),data.loans().size());
        if (lookup != Lookup.AVAILABLE) {
            var unknowns = lookup == Lookup.UNKNOWN_NEEDS_CONFIRMATION
                    ? List.of(row("ref", "debt-lookup", "reason", "대출 조회 실패 또는 미연결: 미보유로 처리하지 않음",
                            "evidence_ids", List.of())) : List.<Map<String,Object>>of();
            return new Projection(scope, nextPayday, row("contracts", List.of(), "quotes", List.of(), "completed_repayments", List.of()),
                    lookup, lookup == Lookup.NOT_APPLICABLE_ALLOWED ? 0L : null, null, List.of(), unknowns, List.of(), Map.of(), quoteObservedAt);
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
            boolean accountKnown = data.lookupStatus("BANK").name().equals("SUCCESS")
                    && account != null && "ACTIVE".equals(account.accountStatus()) && "KRW".equals(account.currencyCode())
                    && Boolean.FALSE.equals(account.isMinus()) && account.balanceAsOf()!=null
                    && account.balanceAsOf().isEqual(scope.asOf()) && money(account.withdrawableAmount()) && money(account.balance())
                    && validSync(data,account.syncId(),"BANK-003",scope.asOf());
            boolean contractKnown = "ACTIVE".equals(loan.status()) && loan.balanceAsOf()!=null
                    && loan.balanceAsOf().isEqual(scope.asOf()) && money(loan.remainingPrincipal()) && termsLinked
                    && validSync(data,loan.syncId(),"BANK-009",scope.asOf());
            Long overdueParts = sum(loan.overduePrincipal(),loan.overdueInterest(),loan.overdueFee());
            boolean overdueKnown = money(loan.overdueAmount())
                    && (loan.overdueAmount()==0L ? Arrays.asList(loan.overduePrincipal(),loan.overdueInterest(),loan.overdueFee())
                            .stream().allMatch(x -> x==null || x==0L)
                        : Objects.equals(overdueParts,loan.overdueAmount()) && Boolean.TRUE.equals(loan.overdueInScheduledAmount()));
            if (!contractKnown || !accountKnown || !overdueKnown) {
                unknowns.add(row("ref",loanRef,"reason","대출 약정·출금계좌·미납 포함 관계 확인 필요","evidence_ids",loanEv));
                mandatory = null;
            }
            List<Map<String,Object>> scheduled = new ArrayList<>();
            var dueSchedules = data.loanSchedules().stream().filter(s -> Objects.equals(s.loanId(),loan.id())
                    && (s.dueDate()==null || s.dueDate().isBefore(nextPayday)) && !"PAID".equals(s.status())).toList();
            if (dueSchedules.isEmpty() && (loan.nextInterestRepayDate()==null
                    || loan.nextInterestRepayDate().isBefore(nextPayday))) {
                unknowns.add(row("ref",loanRef,"reason","다음 이자 납부 일정의 근거 확인 필요","evidence_ids",loanEv));
                mandatory = null;
            }
            if (money(loan.overdueAmount()) && loan.overdueAmount()>0L
                    && (dueSchedules.size()!=1 || !money(sum(dueSchedules.getFirst().principalDue(),
                            dueSchedules.getFirst().interestDue(),dueSchedules.getFirst().otherDue()))
                        || sum(dueSchedules.getFirst().principalDue(),dueSchedules.getFirst().interestDue(),
                                dueSchedules.getFirst().otherDue()) < loan.overdueAmount())) {
                overdueKnown = false;
                mandatory = null;
                unknowns.add(row("ref",loanRef,"reason","미납액이 포함된 단일 납부 일정 확인 필요","evidence_ids",loanEv));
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
                // 합성 시연 원천의 회차별 상세와 예정 출금 총액은 서로 다른 정보다.
                // 출금 합계만 명시된 경우 동일 회차의 추정치로 보존한다. 약정 원금/이자를 생성하지 않는다.
                boolean estimated = required==null && flow!=null && "MOCK".equals(flow.sourceType())
                        && "ESTIMATED".equals(flow.certainty()) && "MOCK".equals(schedule.sourceType())
                        && money(flow.amount()) && componentsFit(flow.amount(),schedule.principalDue(),
                                schedule.interestDue(),schedule.otherDue());
                if (estimated) required = flow.amount();
                var paidRows = data.loanRepayments().stream().filter(r -> Objects.equals(r.loanId(),loan.id())
                        && Objects.equals(r.scheduleId(),schedule.id())).toList();
                Long paid = 0L;
                for (var r : paidRows) {
                    if ("CANCELLED".equals(r.status()) || reversed.contains(r.id())) continue;
                    if (!"COMPLETED".equals(r.status()) || r.reversalOfId()!=null || r.transDate()==null
                            || r.transDate().isAfter(today) || !validSync(data,r.syncId(),"BANK-010",scope.asOf())) {
                        paid = null; break;
                    }
                    paid = sum(paid,r.amount());
                }
                Long existing = source==null ? null : number(source.get("existing_funded_krw"));
                Long newRequired = calculator.newRequired(required,paid,existing);
                boolean verified = contractKnown && accountKnown && overdueKnown && schedule.asOf()!=null
                        && !schedule.asOf().isAfter(scope.asOf()) && schedule.dueDate()!=null
                        && Set.of("MOCK","CUSTOMER_CONFIRMED").contains(schedule.sourceType())
                        && Set.of("SCHEDULED","PARTIALLY_PAID","OVERDUE").contains(schedule.status())
                        && flow!=null && "LOAN".equals(flow.sourceKind()) && "OUT".equals(flow.direction())
                        && Objects.equals(flow.paymentAccountId(),loan.repayAccountId())
                        && Objects.equals(flow.scheduledDate(),schedule.dueDate())
                        && Objects.equals(required,flow.amount())
                        && flow.expectedProcessingDate()!=null && flow.expectedProcessingDate().isBefore(nextPayday)
                        && source!=null && newRequired!=null
                        && verifiedDebtFunding(data,cashflow,refs,flow,accountRef,existing)
                        && Objects.equals(required,number(source.get("required_krw")))
                        && Objects.equals(paid,number(source.get("paid_krw")))
                        && Objects.equals(newRequired,number(source.get("new_required_krw")))
                        && Set.of("confirmed","estimated","conditional").contains(source.get("certainty"))
                        && (!estimated || !"confirmed".equals(source.get("certainty")))
                        && Objects.equals(accountRef,source.get("account_ref"))
                        && seen.add(flowRef);
                if (!verified) {
                    mandatory = null;
                    unknowns.add(row("ref",scheduleRef,"reason","납부액·완료 거래·기존 확보금 또는 현금흐름 연결 미확인",
                            "evidence_ids",scheduleEv));
                } else mandatory = sum(mandatory,newRequired);
                // 동일 flow 참조로 #20 의무를 보강한다. 이 목록을 #20 합계에 다시 더하지 않는다.
                List<String> evidence = new ArrayList<>(scheduleEv);
                evidence.addAll(loanEv);
                evidence.addAll(termEv);
                for (var r : paidRows) {
                    if ("COMPLETED".equals(r.status()) && r.reversalOfId()==null && !reversed.contains(r.id())
                            && r.transDate()!=null && !r.transDate().isAfter(today) && money(r.amount())
                            && validSync(data,r.syncId(),"BANK-010",scope.asOf()))
                        evidence.addAll(refs.evidence(refs.ref("repayment",r.id()),"MOCK_BANK",
                                refs.day(r.transDate()),"confirmed","모의 완료 대출 상환 실적"));
                }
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
            if (!Set.of("VERIFIED","MOCK").contains(loan.exemptionRuleStatus())
                    || (loan.exemptionPeriodStart()!=null && today.isBefore(loan.exemptionPeriodStart()))
                    || (loan.exemptionPeriodEnd()!=null && today.isAfter(loan.exemptionPeriodEnd()))
                    || (loan.nextExemptionDate()!=null && !loan.nextExemptionDate().isAfter(today))) exemption = null;
            contracts.add(row("loan_ref",loanRef,"product_ref",termsLinked?refs.ref("product",loan.productId()):null,
                    "terms_ref",termsLinked?refs.ref("terms",term.id()):null,"payment_account_ref",accountRef,
                    "remaining_principal_krw",loan.remainingPrincipal(),"original_principal_krw",loan.originalLoanAmount(),
                    "contract_rate",termsLinked && DebtRepaymentCalculator.rate(loan.interestRate())?loan.interestRate():null,
                    "rate_type",loan.interestRateType(),
                    "rate_from_day",refs.day(loan.interestRateEffectiveFrom()),"rate_to_day",refs.day(loan.interestRateEffectiveTo()),
                    "origination_day",refs.day(loan.originalLoanDate()),"renewal_day",refs.day(loan.renewedAt()),
                    "maturity_day",refs.day(loan.maturityDate()),"repayment_method",loan.repaymentMethod(),
                    "contract_change_type",loan.contractEventType(),"overdue_principal_krw",loan.overduePrincipal(),
                    "overdue_interest_krw",loan.overdueInterest(),"overdue_fee_krw",loan.overdueFee(),
                    "overdue_in_scheduled",loan.overdueInScheduledAmount(),"partial_allowed",loan.partialRepaymentAllowed(),
                    "min_partial_krw",loan.minimumPartialRepayment(),"max_partial_krw",loan.maximumPartialRepayment(),
                    "fee_rate",termsLinked && DebtRepaymentCalculator.rate(loan.prepaymentFeeRate())?loan.prepaymentFeeRate():null,
                    "fee_exemption_limit_krw",loan.exemptionLimitTotal(),
                    "fee_exemption_used_krw",loan.exemptionLimitUsed(),"fee_exemption_remaining_krw",exemption,
                    "next_exemption_day",refs.day(loan.nextExemptionDate()),"terms_evidence_refs",termEv,
                    "scheduled_obligations",scheduled));
            for (var r : data.loanRepayments()) {
                if (!Objects.equals(r.loanId(),loan.id()) || !"COMPLETED".equals(r.status()) || reversed.contains(r.id())
                        || r.reversalOfId()!=null || r.transDate()==null || r.transDate().isAfter(today) || !money(r.amount())
                        || !validSync(data,r.syncId(),"BANK-010",scope.asOf())) continue;
                String ref = refs.ref("repayment",r.id());
                var ev = refs.evidence(ref,"MOCK_BANK",refs.day(r.transDate()),"confirmed","모의 완료 대출 상환 실적");
                repayments.add(row("transaction_ref",ref,"loan_ref",loanRef,"day",refs.day(r.transDate()),
                        "paid_krw",r.amount(),"evidence_refs",ev));
            }
            if (!includeQuotes) continue;
            for (var q : data.loanRepaymentQuotes()) {
                if (!Objects.equals(q.loanId(),loan.id()) || q.quoteAsOf()==null || q.quoteAsOf().isAfter(scope.asOf())
                        || !"MOCK_BANK".equals(q.quoteSource()) || q.executionDate()==null
                        || !DebtRepaymentCalculator.positive(q.principalAmount())) continue;
                String quoteRef = refs.ref("quote",q.id());
                Quote quote = new Quote(quoteRef,loanRef,q.executionDate(),q.principalAmount(),q.prepaymentFeeAmount(),
                        q.accruedInterestAmount(),q.settlementInterestAmount(),q.otherSettlementAmount(),q.totalDebitAmount(),
                        q.comparisonEndDate(),q.comparisonInterestAmount(),q.quoteAsOf(),q.quoteValidUntil(),q.quoteSource(),q.verificationStatus());
                quotes.add(quote);
                var assessed = calculator.assess(data.loanRepaymentQuotes().stream()
                                .filter(other -> Objects.equals(other.loanId(),loan.id()))
                                // 아래 검산 대상과 동일하게 원천 기준시각까지 발급된 유효한 시각의 견적만 사용한다.
                                .filter(other -> other.quoteAsOf()!=null && !other.quoteAsOf().isAfter(scope.asOf()))
                                .map(other -> new Quote(refs.ref("quote",other.id()),loanRef,other.executionDate(),other.principalAmount(),
                                        other.prepaymentFeeAmount(),other.accruedInterestAmount(),other.settlementInterestAmount(),
                                        other.otherSettlementAmount(),other.totalDebitAmount(),other.comparisonEndDate(),
                                        other.comparisonInterestAmount(),other.quoteAsOf(),other.quoteValidUntil(),
                                        other.quoteSource(),other.verificationStatus())).toList(),
                        loanRef,quote.executionDate(),quote.principal(),quoteObservedAt,
                        DebtRepaymentCalculator.MAX_KRW,DebtRepaymentCalculator.MAX_KRW);
                boolean current = assessed.quote()!=null && quoteRef.equals(assessed.quote().ref())
                        && Boolean.TRUE.equals(assessed.feasible());
                if (current) refs.liveQuote(quoteRef,quote.validUntil());
                String certainty = current ? "conditional" : "unknown";
                var ev = refs.evidence(quoteRef,"MOCK_BANK",refs.day(q.quoteAsOf()),certainty,"날짜·원금별 모의 상환 견적");
                quoteRows.add(row("quote_ref",quoteRef,"loan_ref",loanRef,"principal_krw",quote.principal(),
                        "fee_krw",quote.fee(),"settlement_interest_krw",quote.settlementInterest(),"other_cost_krw",quote.otherCost(),
                        "total_debit_krw",current?assessed.totalDebit():null,"execution_day",refs.day(quote.executionDate()),
                        "as_of_day",refs.day(quote.asOf()),"valid_until_day",refs.day(quote.validUntil()),
                        "source","MOCK_BANK","certainty",certainty,"evidence_refs",ev));
            }
        }
        // #20에 있지만 고객 대출 일정과 연결하지 못한 의무를 누락시키지 않는다.
        for (var obligation : cashflow.obligations()) {
            if ("LOAN".equals(obligation.get("kind")) && !seen.contains(obligation.get("obligation_ref"))) {
                mandatory = null;
                unknowns.add(row("ref",obligation.get("obligation_ref"),"reason","대출 예정 출금과 약정 일정 연결 확인 필요",
                        "evidence_ids",obligation.get("evidence_ids")));
            }
        }
        V5RequestAssembler.verifyEvidence(unknowns,refs.evidenceIds());
        V5RequestAssembler.verifyEvidence(obligations,refs.evidenceIds());
        Long budget = number(cashflow.factFields().get("allocation_budget_krw"));
        Long totalMandatory = cashflow.calculation().baseline().mandatoryNeedKrw();
        // #20의 계좌별 부족액은 기존 자유 현금까지 고려한다. 대출 의무액을 다시 더하지 않는다.
        Long optionalCap = mandatory!=null && !cashflow.calculation().unresolved() && money(budget)
                && money(totalMandatory) && totalMandatory<=budget ? budget-totalMandatory : null;
        Map<String,Long> accountCaps = new HashMap<>();
        // 선택한 월급을 출금 계좌에 배분하는 전제. 타 계좌로 이동이 필요한 경우 #21에서 이체 계획을 검증한다.
        if (optionalCap!=null && data.paydaySettings().size()==1) {
            Long salaryAccountId = data.paydaySettings().getFirst().salaryAccountId();
            for (var account : data.bankAccounts()) {
                if (!Objects.equals(account.id(),salaryAccountId) || !"ACTIVE".equals(account.accountStatus())
                        || !"KRW".equals(account.currencyCode()) || !Boolean.FALSE.equals(account.isMinus())
                        || !money(account.balance()) || !money(account.withdrawableAmount())
                        || account.balanceAsOf()==null || !account.balanceAsOf().isEqual(scope.asOf())) continue;
                String accountRef = refs.ref("bank",account.id());
                var rows = cashflow.calculation().baseline().dailyBalances().stream()
                        .filter(b -> accountRef.equals(b.accountRef())).toList();
                long days = java.time.temporal.ChronoUnit.DAYS.between(today,nextPayday);
                if (rows.size()!=days || rows.stream().map(LivingCashflowCalculator.DailyBalance::day).distinct().count()!=days
                        || rows.stream().anyMatch(b -> b.day()==null || b.day().isBefore(today)
                            || !b.day().isBefore(nextPayday) || b.balanceKrw()==null)) continue;
                accountCaps.put(accountRef,Math.min(optionalCap,Math.min(account.balance(),account.withdrawableAmount())));
            }
        }
        return new Projection(scope, nextPayday, row("contracts",contracts,"quotes",quoteRows,"completed_repayments",repayments),
                lookup,mandatory,optionalCap,List.copyOf(obligations),List.copyOf(unknowns),List.copyOf(quotes),Map.copyOf(accountCaps),quoteObservedAt);
    }

    /**
     * #21에서 동일 버전의 검증된 선택 예산과 실행일 출금 가능액으로 호출한다.
     * 정확한 견적이 없거나 부분상환 한도/약정/의무가 불명확하면 후보를 확정하지 않는다.
     */
    public Map<String,Object> quoteCalculation(V5RequestAssembler.Scope scope, FinancialSnapshot data, V5References refs,
                                               Projection projection, Map<String,Object> context, String requestId,
                                               String loanRef, LocalDate date, long principal, Long optionalBudget,
                                               Long availableCash) {
        validateContext(scope,data,refs,projection,context);
        var loan = ownedLoan(data,refs,loanRef);
        Assessment assessed = calculator.assess(projection.quotes(),loanRef,date,principal,projection.quoteObservedAt(),optionalBudget,availableCash);
        List<String> evidence = new ArrayList<>();
        if (assessed.quote()!=null) evidence.add("ev-"+assessed.quote().ref());
        if (refs.evidenceIds().contains("ev-"+loanRef)) evidence.add("ev-"+loanRef);
        if (data.productTerms().stream().anyMatch(t -> Objects.equals(t.id(),loan.appliedTermsId()))) {
            String termEvidence = "ev-"+refs.ref("terms",loan.appliedTermsId());
            if (refs.evidenceIds().contains(termEvidence)) evidence.add(termEvidence);
        }
        if (!refs.evidenceIds().containsAll(evidence)) throw new IllegalStateException("견적 근거 불일치");
        String calculationId = "calc-"+UUID.randomUUID();
        boolean permitted = projection.lookup()==Lookup.AVAILABLE && projection.mandatoryNewKrw()!=null
                && projection.unknowns().isEmpty() && money(optionalBudget) && money(projection.optionalBudgetCap())
                && optionalBudget<=projection.optionalBudgetCap() && "ACTIVE".equals(loan.status())
                && Boolean.TRUE.equals(loan.partialRepaymentAllowed())
                && money(loan.minimumPartialRepayment()) && money(loan.maximumPartialRepayment())
                && money(loan.remainingPrincipal()) && principal>=loan.minimumPartialRepayment()
                && principal<=loan.maximumPartialRepayment() && principal<=loan.remainingPrincipal()
                && date!=null && loan.maturityDate()!=null && !date.isAfter(loan.maturityDate())
                && date.isBefore(projection.nextPayday()) && loan.repayAccountId()!=null
                && Objects.equals(loan.overdueAmount(),0L);
        Long accountCap = data.bankAccounts().stream().filter(a -> Objects.equals(a.id(),loan.repayAccountId()))
                .map(a -> refs.ref("bank",a.id())).findFirst().map(projection.accountBudgetCaps()::get).orElse(null);
        boolean candidate = Boolean.TRUE.equals(assessed.feasible()) && permitted && money(accountCap)
                && assessed.totalDebit()<=accountCap;
        // 원금의 범위/유효일/가용액이 확인된 견적만 조건부 옵션을 반환한다.
        // 오늘의 견적도 #57 승인·최신 견적 재검증 전 VALID나 실행 가능으로 확정하지 않는다.
        Map<String,Object> option = candidate ? row(
                "option_id","opt-"+assessed.quote().ref(),"alternative_group","debt-"+loanRef,
                "scenario_id",null,"purpose","EXTRA_REPAYMENT","target_ref",loanRef,
                "account_ref",refs.ref("bank",loan.repayAccountId()),"obligation_ref",null,
                "new_allocation_krw",assessed.totalDebit(),"existing_funding",List.of(),
                "execution_total_krw",assessed.totalDebit(),"execution_day",refs.day(date),
                "available_from_day",0,"deadline_day",null,"quote_ref",assessed.quote().ref(),
                "conditions",List.of("모의 견적. 실행 전 동일 날짜와 원금으로 견적 및 가용잔액 재확인"),
                "effects",List.of(),"calculation_refs",List.of(calculationId),"evidence_refs",evidence,
                "certainty","conditional","validation_status","CONDITIONAL",
                "amount_range",row("min_krw",assessed.totalDebit(),"max_krw",assessed.totalDebit(),"step_krw",1)) : null;
        String status = assessed.status()==QuoteStatus.INFEASIBLE ? "REJECTED" : candidate ? "CONDITIONAL" : "UNKNOWN";
        List<Map<String,Object>> blockers = candidate ? List.of() :
                List.of(row("code",Boolean.TRUE.equals(assessed.feasible())?"DEBT_CONDITIONS_UNKNOWN":assessed.status().name(),
                        "message","견적·납부 의무·약정·가용액 또는 실행일 조건 재확인 필요","evidence_refs",evidence));
        var result = row("request_id",requestId,"calculation_id",calculationId,"context",context,
                "status",status,"amount_krw",assessed.totalDebit(),"effects",List.of(),
                "option",option,"forecast",null,"asset_score",null,"blockers",blockers,"evidence_refs",evidence);
        V5Continuation.validateServerSchema(schema,"internal/calculation-result",result);
        return result;
    }

    /** 같은 원금의 오늘/대기 모의 비용 차이. 계약 금리 적용기간이 확인되지 않으면 확정 효과 없음. */
    public Map<String,Object> waitingCostCalculation(V5RequestAssembler.Scope scope, FinancialSnapshot data,
            V5References refs, Projection projection, Map<String,Object> context, String requestId,
            String loanRef, LocalDate waitingDate, long principal, LocalDate comparisonEnd) {
        validateContext(scope,data,refs,projection,context);
        var loan = ownedLoan(data,refs,loanRef);
        LocalDate today = scope.asOf().atZoneSameInstant(SEOUL).toLocalDate();
        if (!Objects.equals(number(context.get("comparison_end_day")),
                comparisonEnd==null?null:Long.valueOf(refs.day(comparisonEnd)))) {
            throw new IllegalStateException("비교 종료일 불일치");
        }
        // 고객 계약 금리의 적용기간 또는 만기 미확인인 경우 비용 비교를 추정하지 않는다.
        boolean rateKnown = loan.interestRateEffectiveFrom()!=null && loan.interestRateEffectiveTo()!=null
                && waitingDate!=null && !today.isBefore(loan.interestRateEffectiveFrom())
                && !waitingDate.isAfter(loan.interestRateEffectiveTo()) && loan.maturityDate()!=null
                && comparisonEnd!=null && !comparisonEnd.isAfter(loan.maturityDate());
        // P01의 모의 적용금리로 단순 대기비용을 추정할 수 있지만 미확인 약정/만기를 확정하지 않는다.
        boolean mockRate = waitingDate!=null && comparisonEnd!=null && loan.interestRateEffectiveFrom()==null
                && loan.interestRateEffectiveTo()==null && loan.maturityDate()==null
                && "MOCK".equals(loan.exemptionRuleStatus()) && Objects.equals(loan.nextExemptionDate(),waitingDate)
                && mockRateMatches(data,loan);
        var comparison = calculator.compare(projection.quotes(),loanRef,principal,today,waitingDate,comparisonEnd,
                rateKnown||mockRate?loan.interestRate():null,projection.quoteObservedAt());
        List<String> evidence = new ArrayList<>();
        for (LocalDate day : Arrays.asList(today,waitingDate)) {
            if (day==null) continue;
            var assessment = calculator.assess(projection.quotes(),loanRef,day,principal,projection.quoteObservedAt(),
                    DebtRepaymentCalculator.MAX_KRW,DebtRepaymentCalculator.MAX_KRW);
            if (assessment.quote()!=null) evidence.add("ev-"+assessment.quote().ref());
        }
        if (refs.evidenceIds().contains("ev-"+loanRef)) evidence.add("ev-"+loanRef);
        if (data.productTerms().stream().anyMatch(t -> Objects.equals(t.id(),loan.appliedTermsId()))) {
            String termEvidence = "ev-"+refs.ref("terms",loan.appliedTermsId());
            if (refs.evidenceIds().contains(termEvidence)) evidence.add(termEvidence);
        }
        evidence = evidence.stream().distinct().toList();
        if (!refs.evidenceIds().containsAll(evidence)) throw new IllegalStateException("대기 비용 근거 불일치");
        boolean known = comparison.comparisonCostDifference()!=null && projection.lookup()==Lookup.AVAILABLE
                && evidence.contains("ev-"+loanRef)
                && evidence.stream().anyMatch(id -> id.startsWith("ev-terms-"))
                && money(loan.remainingPrincipal()) && principal<=loan.remainingPrincipal()
                && "ACTIVE".equals(loan.status()) && Boolean.TRUE.equals(loan.partialRepaymentAllowed())
                && (loan.maximumPartialRepayment()==null || principal<=loan.maximumPartialRepayment())
                && (loan.minimumPartialRepayment()==null || principal>=loan.minimumPartialRepayment());
        var effect = known ? List.of(row("metric","WAIT_COST_ADVANTAGE","amount_krw",comparison.comparisonCostDifference(),
                "score",null,"comparison_end_day",refs.day(comparisonEnd),"tax_basis","UNKNOWN",
                "certainty",rateKnown?"conditional":"estimated","evidence_refs",evidence)) : List.<Map<String,Object>>of();
        var blockers = List.of(row("code","NET_DEBT_EFFECT_UNCONFIRMED","message",
                "모의 대기 비용과 세후 순금융효과는 다름. 동일 종료일 상환표·정산 조건 확인 필요","evidence_refs",evidence));
        var result = row("request_id",requestId,"calculation_id","calc-"+UUID.randomUUID(),"context",context,
                "status",known?"CONDITIONAL":"UNKNOWN","amount_krw",known?comparison.comparisonCostDifference():null,
                "effects",effect,"option",null,"forecast",null,"asset_score",null,"blockers",blockers,
                "evidence_refs",evidence);
        V5Continuation.validateServerSchema(schema,"internal/calculation-result",result);
        return result;
    }

    /** 서버가 확정한 CALC 결과만 wire fact_pack의 options에 붙인다. 동일 옵션 ID 중복 금지. */
    public List<Map<String,Object>> factPackOptions(V5RequestAssembler.Scope scope, V5References refs,
                                                    List<Map<String,Object>> results) {
        refs.requireScope(scope.authenticatedUserId(),scope.runId(),scope.dataVersion(),scope.asOf());
        List<Map<String,Object>> options = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (var result : results) {
            V5Continuation.validateServerSchema(schema,"internal/calculation-result",result);
            Map<?,?> context = (Map<?,?>)result.get("context");
            if (!scope.runId().toString().equals(context.get("run_id"))
                    || !Objects.equals(scope.dataVersion(),number(context.get("data_version"))))
                throw new IllegalStateException("다른 분석 자료의 계산 결과");
            V5RequestAssembler.verifyEvidence(result,refs.evidenceIds());
            if (!"CONDITIONAL".equals(result.get("status")) || result.get("option")==null) continue;
            if (!(result.get("option") instanceof Map<?,?> raw)) throw new IllegalStateException("대출 옵션 형식 오류");
            if (!"EXTRA_REPAYMENT".equals(raw.get("purpose")) || !"CONDITIONAL".equals(raw.get("validation_status"))
                    || !"conditional".equals(raw.get("certainty"))
                    || !refs.refsOf("loan").contains(raw.get("target_ref"))
                    || !refs.refsOf("bank").contains(raw.get("account_ref"))
                    || !refs.refsOf("quote").contains(raw.get("quote_ref"))
                    || !Objects.equals(number(result.get("amount_krw")),number(raw.get("new_allocation_krw")))
                    || !Objects.equals(number(result.get("amount_krw")),number(raw.get("execution_total_krw")))
                    || !(raw.get("amount_range") instanceof Map<?,?> range)
                    || !Objects.equals(number(result.get("amount_krw")),number(range.get("min_krw")))
                    || !Objects.equals(number(result.get("amount_krw")),number(range.get("max_krw")))
                    || !List.of(result.get("calculation_id")).equals(raw.get("calculation_refs"))
                    || !List.of().equals(raw.get("existing_funding"))
                    || !seen.add((String)raw.get("option_id"))) throw new IllegalStateException("대출 옵션 중복 또는 상태 오류");
            var wire = new LinkedHashMap<String,Object>();
            raw.forEach((key,value) -> wire.put((String)key,value));
            wire.put("evidence_ids",wire.remove("evidence_refs"));
            List<Map<String,Object>> effects = new ArrayList<>();
            for (Object item : (List<?>)wire.get("effects")) {
                Map<String,Object> mapped = new LinkedHashMap<>();
                ((Map<?,?>)item).forEach((key,value) -> mapped.put((String)key,value));
                mapped.put("evidence_ids",mapped.remove("evidence_refs"));
                effects.add(mapped);
            }
            wire.put("effects",effects);
            options.add(wire);
        }
        return List.copyOf(options);
    }

    void validateContext(V5RequestAssembler.Scope scope, FinancialSnapshot data, V5References refs,
                                 Projection projection, Map<String,Object> context) {
        if (scope==null || projection==null || !scope.equals(projection.scope()) || projection.nextPayday()==null
                || scope.runId()==null || scope.asOf()==null || data==null || refs==null)
            throw new IllegalStateException("서버 대출 계산 범위 불일치");
        assembler.registerSources(scope,data,refs);
        V5Continuation.validateServerSchema(schema,"internal/context",context);
        if (!scope.runId().toString().equals(context.get("run_id"))
                || !Objects.equals(scope.dataVersion(),number(context.get("data_version")))
                || !Objects.equals(Long.valueOf(refs.day(projection.nextPayday())),number(context.get("next_payday"))))
            throw new IllegalStateException("계산 자료 버전 또는 급여주기 불일치");
    }

    private static LoanRow ownedLoan(FinancialSnapshot data,V5References refs,String loanRef) {
        return data.loans().stream().filter(l -> Objects.equals(loanRef,refs.ref("loan",l.id())))
                .findFirst().orElseThrow(() -> new IllegalStateException("고객 소유 대출 참조 없음"));
    }

    /** 공통 입력도 같은 판정 사용. 누락된 범위를 조회 성공 0건으로 전송하지 않는다. */
    static LookupStatus verifiedLoanLookupStatus(FinancialSnapshot data) {
        LookupStatus status=data.lookupStatus("LOAN");
        if (status==null) return LookupStatus.FAILED;
        return status==LookupStatus.SUCCESS && !completeLoanLookup(data,data.dataAsOf())
                ? LookupStatus.PARTIAL : status;
    }

    /** #24/#20에서 이미 인정한 동일 회차의 DEBT 재원만 차감한다. 목적·원천·금액 교차검증. */
    static boolean verifiedDebtFunding(FinancialSnapshot data,V5CashflowProjection.Projection cashflow,
            V5References refs,PlannedCashflowRow flow,String accountRef,Long expected) {
        if (!money(expected) || flow==null || accountRef==null) return false;
        // 선택 급여 정책에서는 원천에 예약이 있더라도 이번 의무를 줄이는 기존 재원으로 인정하지 않는다.
        // 실제 납부 및 회차 연결은 호출부에서 별도로 검증한다.
        if (cashflow.selectedPrincipalOnly())
            return expected == 0L && cashflow.existingFunds().isEmpty();
        String flowRef=refs.ref("flow",flow.id());
        Set<String> seen=new HashSet<>();
        Long total=0L;
        for (var fund : cashflow.existingFunds()) {
            if (!flowRef.equals(fund.get("obligation_ref"))) continue;
            String ref=(String)fund.get("earmark_ref");
            Long amount=number(fund.get("remaining_krw"));
            if (ref==null || !seen.add(ref) || !accountRef.equals(fund.get("account_ref"))
                    || !"DEBT".equals(fund.get("purpose")) || !DebtRepaymentCalculator.positive(amount)
                    || !Set.of("confirmed","conditional").contains(fund.get("certainty"))
                    || !(fund.get("evidence_ids") instanceof List<?> ids) || ids.isEmpty()
                    || !refs.evidenceIds().containsAll(ids)) return false;
            var sources=data.fundReservations().stream().filter(r -> Objects.equals(flow.id(),r.plannedCashflowId())
                    && Objects.equals(flow.paymentAccountId(),r.accountId())
                    && ref.equals(refs.ref("reservation",r.id()))).toList();
            if (sources.size()!=1) return false;
            var source=sources.getFirst();
            if (!"DEBT".equals(source.purpose()) || !"ACTIVE".equals(source.status())
                    || !Set.of("MOCK_BANK","CUSTOMER_CONFIRMED").contains(source.sourceType())
                    || !Objects.equals(amount,source.remainingAmount())
                    || !money(source.reservedAmount()) || amount>source.reservedAmount()) return false;
            total=sum(total,amount);
        }
        // 유효한 회차 예약이 투영에서 누락되어도 자유재원 또는 0원으로 처리하지 않는다.
        for (var source : data.fundReservations()) {
            if (!Objects.equals(flow.id(),source.plannedCashflowId()) || Set.of("USED","RELEASED").contains(source.status())) continue;
            if (!seen.contains(refs.ref("reservation",source.id()))) return false;
        }
        return Objects.equals(expected,total);
    }

    private static boolean completeLoanLookup(FinancialSnapshot data,OffsetDateTime asOf) {
        // 미보유도 목록·상세·상환이력 세 범위의 조회 성공과 결과 건수가 확인되어야 한다.
        return countMatches(data,"BANK-008",asOf,data.loans().size())
                && countMatches(data,"BANK-009",asOf,data.loans().size())
                && countMatches(data,"BANK-010",asOf,data.loanRepayments().size());
    }

    private static boolean countMatches(FinancialSnapshot data,String endpoint,OffsetDateTime asOf,int count) {
        var latest = latestSyncs(data,endpoint);
        return !latest.isEmpty() && latest.stream().allMatch(s -> validProof(s,asOf))
                && latest.stream().mapToLong(s -> s.resultCount()).sum()==count;
    }

    private static List<FinanceSyncRow> latestSyncs(FinancialSnapshot data,String endpoint) {
        Map<String,FinanceSyncRow> latest = new HashMap<>();
        for (var s : data.financeSyncs()) {
            if (!endpoint.equals(s.endpointCode()) || !"0010001".equals(s.institutionCode())
                    || !"MOCK_MYDATA".equals(s.sourceSystem()) || s.requestedAt()==null || s.id()==null) continue;
            latest.merge(s.scope()+":"+s.scopeKey(),s,(a,b)->{
                int byTime=a.requestedAt().toInstant().compareTo(b.requestedAt().toInstant());
                return byTime>0 || byTime==0 && a.id()>b.id()?a:b;
            });
        }
        return List.copyOf(latest.values());
    }

    private static boolean validProof(FinanceSyncRow s,OffsetDateTime asOf) {
        return "SUCCESS".equals(s.lookupStatus()) && Boolean.TRUE.equals(s.allPagesFetched())
                && s.resultCount()!=null && s.resultCount()>=0 && s.dataAsOf()!=null && s.dataAsOf().isEqual(asOf)
                && !s.requestedAt().isAfter(asOf);
    }

    private static boolean validSync(FinancialSnapshot data,Long id,String endpoint,OffsetDateTime asOf) {
        return id!=null && latestSyncs(data,endpoint).stream()
                .anyMatch(s -> Objects.equals(id,s.id()) && validProof(s,asOf));
    }

    private boolean mockRateMatches(FinancialSnapshot data,LoanRow loan) {
        if (!DebtRepaymentCalculator.rate(loan.interestRate()) || loan.appliedTermsId()==null) return false;
        return data.productTerms().stream().filter(t -> Objects.equals(t.id(),loan.appliedTermsId())
                && Objects.equals(t.productId(),loan.productId()) && t.rulesJson()!=null).anyMatch(t -> {
            try {
                var rules = schema.readObject(t.rulesJson());
                return "MOCK_CONTRACT".equals(rules.get("source")) && "MOCK_BANK".equals(rules.get("quote_source"))
                        && rules.get("interest_rate") instanceof Number rate
                        && loan.interestRate().compareTo(new BigDecimal(rate.toString()))==0;
            } catch (RuntimeException e) { return false; }
        });
    }

    private static boolean componentsFit(long total,Long... components) {
        long known = 0L;
        for (Long value : components) {
            if (value==null) continue;
            if (!money(value) || value>total-known) return false;
            known += value;
        }
        return true;
    }

    private static Long number(Object value) {
        if (!(value instanceof Number n)) return null;
        try { return new BigDecimal(n.toString()).longValueExact(); }
        catch (ArithmeticException e) { return null; }
    }
}
