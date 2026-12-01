package com.won.payday.ai.service;

import com.won.payday.ai.dto.*;
import com.won.payday.ai.dto.FinancialSnapshot.*;
import com.won.payday.ai.dto.PreparedAnalysisInputs.SourceReference;
import com.won.payday.global.domain.FinanceEnums.AgentType;
import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 현재 분야별 AI v3 검토안을 위한 변환기.
 * 금융정보 조회, 실제 LLM 호출, 고객 승인과 분리한다.
 */
@Service
@RequiredArgsConstructor
public class SpecialistInputAssembler {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final long MAX_MONEY = 9_007_199_254_740_991L;
    private final AiJsonSchemaValidator json;

    public PreparedAnalysisInputs prepare(FinancialSnapshot snapshot, InitialAnalysisContext context) {
        var a = new Assembly(snapshot, context, json);
        var base = a.common();
        var cashflow = new AiInputDto(AgentType.CASHFLOW, a.cashflow(base));
        var debt = new AiInputDto(AgentType.DEBT, a.debt(base));
        var saving = new AiInputDto(AgentType.SAVING_INVESTMENT, a.savingInvestment(base));
        for (var input : List.of(cashflow, debt, saving)) json.validate(input.schemaName(), input.payload());
        return new PreparedAnalysisInputs(cashflow, debt, saving, a.supervisorBase(base),
                a.tokens.byToken, a.loanAnalysisRequired());
    }

    /** 내부 식별자를 한 분석 요청 내에서만 유효한 가명으로 바꾼다. */
    private static final class Tokens {
        private final String namespace = "R-" + UUID.randomUUID();
        private final Map<SourceReference, String> byReference = new LinkedHashMap<>();
        private final Map<String, SourceReference> byToken = new LinkedHashMap<>();

        String id(String kind, Long dbId) {
            if (dbId == null) return null;
            var key = new SourceReference(kind, dbId);
            return byReference.computeIfAbsent(key, k -> {
                String token = namespace + "-" + (byReference.size() + 1);
                byToken.put(token, k);
                return token;
            });
        }

        List<String> sources(Object... pairs) {
            var ids = new LinkedHashSet<String>();
            for (int i = 0; i < pairs.length; i += 2) {
                var id = id((String) pairs[i], (Long) pairs[i + 1]);
                if (id != null) ids.add(id);
            }
            return List.copyOf(ids);
        }
    }

    private static final class Assembly {
        private final FinancialSnapshot s;
        private final InitialAnalysisContext c;
        private final AiJsonSchemaValidator json;
        private final Tokens tokens = new Tokens();
        private final String analysisId = "A-" + UUID.randomUUID();
        private final String snapshotId = "S-" + UUID.randomUUID();
        private final LocalDate analysisDate;
        private final PaydaySettingRow setting;
        private final BankTransactionRow salary;
        private final BankAccountRow salaryAccount;
        private final Map<Long, ProductTermsRow> terms;
        private final Map<Long, Map<String, Object>> rules = new HashMap<>();
        private final Map<Long, FinanceSyncRow> syncs;
        private final Map<Long, BankTransactionRow> transactions;
        private final Map<Long, CardRow> cards;
        private final Map<Long, PlannedCashflowRow> planned;
        private final List<Map<String, Object>> reservations;
        private final Map<String, Object> targetRatio;

        Assembly(FinancialSnapshot s, InitialAnalysisContext c, AiJsonSchemaValidator json) {
            this.s = Objects.requireNonNull(s);
            this.c = Objects.requireNonNull(c);
            this.json = json;
            analysisDate = s.dataAsOf().atZoneSameInstant(KST).toLocalDate();
            if (s.bankAccounts().stream().anyMatch(x -> !"KRW".equals(x.currencyCode()))
                    || s.securitiesAccounts().stream().anyMatch(x -> !"KRW".equals(x.currencyCode()))) {
                throw invalid("현재 원화 기준 계약에서 환율 또는 외화 자산을 확인할 수 없습니다.");
            }
            if (s.paydaySettings().size() != 1) throw invalid("급여계좌 설정이 필요합니다.");
            setting = s.paydaySettings().getFirst();
            transactions = index(s.bankTransactions(), BankTransactionRow::id);
            cards = index(s.cards(), CardRow::id);
            planned = index(s.plannedCashflows(), PlannedCashflowRow::id);
            terms = index(s.productTerms(), ProductTermsRow::id);
            syncs = index(s.financeSyncs(), FinanceSyncRow::id);
            salary = transactions.get(c.salaryTransactionId());
            if (salary == null || !salaryCandidate(salary) || !Objects.equals(salary.accountId(), setting.salaryAccountId())
                    || !atOrBefore(salary.transDate(), salary.transAt())) {
                throw invalid("현재 고객의 확인된 급여 입금만 분석할 수 있습니다.");
            }
            salaryAccount = s.bankAccounts().stream().filter(a -> a.id().equals(setting.salaryAccountId()))
                    .findFirst().orElseThrow(() -> invalid("급여계좌를 찾을 수 없습니다."));
            if (!"KRW".equals(salaryAccount.currencyCode()) || !Boolean.FALSE.equals(salaryAccount.isMinus())
                    || salaryAccount.withdrawableAmount() == null || salaryAccount.balanceAsOf() == null
                    || salaryAccount.balanceAsOf().atZoneSameInstant(KST).toLocalDate().isBefore(salary.transDate())
                    || lookup(salaryAccount.syncId(), "BANK") != LookupStatus.SUCCESS) {
                throw invalid("급여계좌의 현재 가용 재원을 확인할 수 없습니다.");
            }
            if (c.allocationBudget() <= 0 || c.allocationBudget() > Math.min(salary.amount(), MAX_MONEY)
                    || c.availableAllocationAmount() < 0 || c.availableAllocationAmount() > c.allocationBudget()
                    || !c.nextPayday().isAfter(analysisDate) || c.comparisonEndDate().isBefore(c.nextPayday())) {
                throw invalid("배분 원금, 가용액 또는 분석 기간이 올바르지 않습니다.");
            }
            if (s.allocationPlans().stream().anyMatch(p -> Objects.equals(p.depositTxnId(), salary.id())
                    && Set.of("CONFIRMED", "PARTIALLY_EXECUTED", "COMPLETED").contains(p.status()))) {
                throw invalid("이미 확정된 월급 거래입니다.");
            }
            if (!c.reservations().complete()) throw invalid("기존 확보금 조회가 완료되지 않았습니다.");
            reservations = buildReservations();
            long alreadyReserved = reservations.stream()
                    .filter(r -> Objects.equals(r.get("accountId"), token("bank_account", salaryAccount.id())))
                    .map(r -> (Long) r.get("reservedAmount")).reduce(0L, Math::addExact);
            if (salaryAccount.withdrawableAmount() < 0 || alreadyReserved > salaryAccount.withdrawableAmount()) {
                throw invalid("급여계좌 잔액과 기존 확보금이 일치하지 않습니다.");
            }
            long debitLimit = salaryAccount.withdrawableAmount() - alreadyReserved;
            if (c.allocationBudget() > debitLimit) throw invalid("이미 확보한 자금을 제외한 출금 가능액을 초과합니다.");
            targetRatio = obj("stableRatio", setting.targetStableRatio(), "riskRatio", setting.targetRiskRatio());
        }

        private Map<String, Object> common() {
            var bank = merge(s.lookupStatus("BANK"), s.lookupStatus("SAVINGS"));
            return obj("analysisId", analysisId, "snapshotId", snapshotId, "requestRevision", 1,
                    "analysisMode", "INITIAL", "dataAsOf", s.dataAsOf(), "analysisDate", analysisDate,
                    "salaryTransactionId", token("bank_transaction", salary.id()), "salaryDate", salary.transDate(),
                    "salaryAmount", salary.amount(), "allocationBudget", c.allocationBudget(),
                    "availableAllocationAmount", c.availableAllocationAmount(), "assignedBudget", null,
                    "nextPayday", c.nextPayday(), "comparisonEndDate", c.comparisonEndDate(), "currency", "KRW",
                    "rateUnit", "DECIMAL_RATIO", "taxBasis", c.taxBasis().name(), "timezone", "Asia/Seoul",
                    "dataLookupStatus", obj("bank", bank.name(), "card", s.lookupStatus("CARD").name(),
                            "loan", s.lookupStatus("LOAN").name(), "securities", s.lookupStatus("SECURITIES").name()),
                    "customerAnswers", List.of(), "skippedQuestionIds", List.of(),
                    "automaticReanalysisLimit", 1, "automaticReanalysisCount", 0,
                    "accounts", s.bankAccounts().stream().filter(a -> "KRW".equals(a.currencyCode()))
                            .map(this::account).toList(),
                    "existingReservations", reservations,
                    "plannedCashflows", s.plannedCashflows().stream()
                            .filter(p -> !p.scheduledDate().isAfter(c.comparisonEndDate()))
                            .map(this::plannedCashflow).toList(),
                    "customerPreferences", List.of());
        }

        private Map<String, Object> account(BankAccountRow a) {
            return obj("accountId", token("bank_account", a.id()), "balance", a.balance(),
                    "withdrawableAmount", a.withdrawableAmount(), "balanceAsOf", a.balanceAsOf(),
                    "lookupStatus", lookup(a.syncId(), "BANK").name(), "isMinus", a.isMinus());
        }

        private List<Map<String, Object>> buildReservations() {
            var plans = index(s.allocationPlans(), AllocationPlanRow::id);
            var result = new ArrayList<Map<String, Object>>();
            var alreadyCovered = new HashSet<Long>();
            for (var item : s.allocationItems()) {
                if (item.reservedAmount() == 0) continue;
                var plan = plans.get(item.planId());
                if (plan == null || !Set.of("CONFIRMED", "PARTIALLY_EXECUTED", "COMPLETED").contains(plan.status())
                        || plan.confirmedAt() == null || Set.of("EXECUTED", "CANCELLED").contains(item.status())
                        || item.paymentAccountId() == null) {
                    throw invalid("기존 확보금의 확정 상태를 확인할 수 없습니다.");
                }
                long executed = 0;
                for (var e : s.allocationExecutions()) {
                    if (e.itemId().equals(item.id()) && Set.of("EXECUTED", "PARTIALLY_EXECUTED").contains(e.status())) {
                        if (e.executedAmount() == null) throw invalid("기존 실행금액을 확인할 수 없습니다.");
                        executed = Math.addExact(executed, e.executedAmount());
                    }
                }
                long unexecuted = item.plannedAmount() - executed;
                if (unexecuted < 0 || Math.addExact(item.reservedAmount(), item.releasedAmount()) > unexecuted) {
                    throw invalid("기존 확보금과 실행금액이 일치하지 않습니다.");
                }
                if (item.plannedCashflowId() != null) alreadyCovered.add(item.plannedCashflowId());
                result.add(obj("reservationId", token("allocation_item", item.id()),
                        "accountId", token("bank_account", item.paymentAccountId()),
                        "purpose", item.purpose(), "reservedAmount", item.reservedAmount(),
                        "unexecutedAmount", unexecuted, "scheduledDate", item.scheduledDate(),
                        "sourceIds", sources("allocation_item", item.id(), "allocation_plan", plan.id(),
                                "planned_cashflow", item.plannedCashflowId())));
            }
            for (var entry : c.reservations().additionalByCashflowId().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey()).toList()) {
                var p = planned.get(entry.getKey());
                long amount = entry.getValue();
                if (p == null || p.paymentAccountId() == null || p.amount() == null
                        || amount <= 0 || amount > p.amount() || !alreadyCovered.add(p.id())
                        || Set.of("PAID", "CANCELLED").contains(p.status())) {
                    throw invalid("외부에서 확인한 기존 확보금의 지급 일정 또는 금액이 일치하지 않습니다.");
                }
                result.add(obj("reservationId", token("verified_reservation", p.id()),
                        "accountId", token("bank_account", p.paymentAccountId()),
                        "purpose", "확인된 기존 예정 지출 확보금", "reservedAmount", amount,
                        "unexecutedAmount", amount, "scheduledDate", effectiveDate(p),
                        "sourceIds", sources("planned_cashflow", p.id(), "verified_reservation", p.id())));
            }
            return List.copyOf(result);
        }

        private Map<String, Object> plannedCashflow(PlannedCashflowRow p) {
            Long completed = null;
            if ("SCHEDULED".equals(p.status()) && p.matchedTransactionId() == null) completed = 0L;
            if (Set.of("PAID", "PARTIALLY_PAID").contains(p.status()) && p.matchedTransactionId() != null) {
                var t = transactions.get(p.matchedTransactionId());
                if (t != null && "CONFIRMED".equals(t.dedupStatus()) && "OUT".equals(t.direction())
                        && atOrBefore(t.transDate(), t.transAt())) completed = t.amount();
            }
            return obj("scheduledTransactionId", token("planned_cashflow", p.id()),
                    "accountId", token("bank_account", p.paymentAccountId()), "sourceKind", p.sourceKind(),
                    "scheduledDate", p.scheduledDate(), "expectedProcessingDate", p.expectedProcessingDate(),
                    "amount", p.amount(), "completedAmount", completed, "certainty", p.certainty(),
                    "status", p.status(), "sourceIds", sources("planned_cashflow", p.id(),
                            "expense_schedule", p.expenseScheduleId(), "auto_transfer", p.autoTransferId(),
                            "loan_schedule", p.loanScheduleId(), "card_bill", p.cardBillId(),
                            "savings_contract", p.savingsContractId(), "bank_transaction", p.matchedTransactionId()));
        }

        Map<String, Object> cashflow(Map<String, Object> base) {
            var dates = s.bankTransactions().stream()
                    .filter(t -> salaryCandidate(t) && Objects.equals(t.accountId(), salary.accountId())
                            && t.transDate().isBefore(salary.transDate()) && atOrBefore(t.transDate(), t.transAt()))
                    .map(BankTransactionRow::transDate).distinct().sorted(Comparator.reverseOrder()).limit(3).sorted().toList();
            var history = new ArrayList<Map<String, Object>>();
            for (int i = 0; i < dates.size(); i++) {
                LocalDate from = dates.get(i);
                LocalDate to = i + 1 < dates.size() ? dates.get(i + 1) : salary.transDate();
                var ids = s.bankTransactions().stream().filter(t -> !t.transDate().isBefore(from)
                                && t.transDate().isBefore(to) && atOrBefore(t.transDate(), t.transAt()))
                        .map(t -> token("bank_transaction", t.id())).toList();
                history.add(obj("from", from, "toExclusive", to,
                        "lookupStatus", historyCoverage(from, to).name(), "transactionIds", ids));
            }
            LocalDate from = dates.isEmpty() ? salary.transDate().minusMonths(3) : dates.getFirst();
            var includedBills = s.cardBills().stream()
                    .filter(b -> b.paymentDueDate() == null || !b.paymentDueDate().isBefore(from))
                    .filter(b -> b.paymentDueDate() == null || !b.paymentDueDate().isAfter(c.comparisonEndDate())).toList();
            var billIds = new HashSet<Long>();
            includedBills.forEach(b -> billIds.add(b.id()));
            var includedUsages = new HashSet<Long>();
            s.cardBillLines().stream().filter(l -> billIds.contains(l.billId()) && l.cardUsageId() != null)
                    .forEach(l -> includedUsages.add(l.cardUsageId()));
            return extend(base, "salaryAccountId", token("bank_account", salary.accountId()),
                    "livingAccountIds", List.of(token("bank_account", salary.accountId())),
                    "previousPayday", dates.isEmpty() ? null : dates.getLast(), "thisPayday", salary.transDate(),
                    "historyCycles", history,
                    "bankTransactions", s.bankTransactions().stream()
                            .filter(t -> !t.transDate().isBefore(from) && atOrBefore(t.transDate(), t.transAt()))
                            .map(this::bankTransaction).toList(),
                    "cardBills", includedBills.stream().map(this::cardBill).toList(),
                    "cardTransactions", s.cardUsages().stream().filter(t ->
                            (!t.approvalDate().isBefore(from) || includedUsages.contains(t.id()))
                                    && atOrBefore(t.approvalDate(), t.approvalAt()))
                            .map(this::cardUsage).toList(),
                    "availableMaturityFunds", List.of(), "customerExpenseChanges", expenseChanges(),
                    "forecastPolicy", "확인된 급여일 사이의 완료 주기만 사용. 3개 미만 또는 조회 미완료는 근거 부족. 만기 지급 가능액 및 생활비 추가 계좌는 미확인 시 추정하지 않음.");
        }

        private List<String> expenseChanges() {
            return s.expenseSchedules().stream().filter(x -> Boolean.TRUE.equals(x.active())
                            && "ONE_TIME".equals(x.scheduleType()) && x.expenseDate() != null
                            && !x.expenseDate().isBefore(salary.transDate()) && x.expenseDate().isBefore(c.nextPayday()))
                    .map(x -> "일회성 지출: " + token("expense_schedule", x.id()) + " / " + x.expenseDate()
                            + " / " + (x.amount() == null ? "금액 미확인" : x.amount() + "원")
                            + " / " + x.confirmationStatus() + " (예정 현금흐름과 중복 계산 금지)")
                    .toList();
        }

        private LookupStatus historyCoverage(LocalDate from, LocalDate to) {
            var state = s.lookupStatus("BANK");
            if (state != LookupStatus.SUCCESS) return state;
            boolean covered = s.financeSyncs().stream().anyMatch(r -> "BANK".equals(r.scope())
                    && "BANK-004".equals(r.endpointCode()) && "SUCCESS".equals(r.lookupStatus())
                    && Boolean.TRUE.equals(r.allPagesFetched()) && r.rangeStart() != null && r.rangeEnd() != null
                    && !r.rangeStart().isAfter(from) && !r.rangeEnd().isBefore(to.minusDays(1)));
            return covered ? LookupStatus.SUCCESS : LookupStatus.PARTIAL;
        }

        private Map<String, Object> bankTransaction(BankTransactionRow t) {
            var matches = s.transactionMatches().stream().filter(m -> "CONFIRMED".equals(m.matchStatus())
                    && (Objects.equals(m.bankTransactionId(), t.id()) || Objects.equals(m.otherBankTransactionId(), t.id())))
                    .toList();
            return obj("transactionId", token("bank_transaction", t.id()), "accountId", token("bank_account", t.accountId()),
                    "transactionDate", t.transDate(), "transactionAt", t.transAt(), "direction", t.direction(),
                    "amount", t.amount(), "category", t.category(), "classificationStatus", t.classificationStatus(),
                    "dedupStatus", t.dedupStatus(), "consumptionIncluded", t.consumptionIncluded(),
                    "cashflowIncluded", t.cashflowIncluded(), "reversalOfId", token("bank_transaction", t.reversalOfId()),
                    "duplicateGroupId", matches.size() == 1 ? token("transaction_match", matches.getFirst().id()) : null);
        }

        private Map<String, Object> cardBill(CardBillRow b) {
            return obj("billId", token("card_bill", b.id()), "paymentAccountId", token("bank_account", b.settlementAccountId()),
                    "dueDate", b.paymentDueDate(), "confirmedAmount", b.confirmedAmount(),
                    "unpaidAmount", b.unpaidAmount(), "unbilledAmount", null, "estimatedUnbilledDueDate", null,
                    "lookupStatus", lookup(b.syncId(), "CARD").name(), "sourceIds", sources("card_bill", b.id(), "finance_sync", b.syncId()));
        }

        private Map<String, Object> cardUsage(CardUsageRow u) {
            var billIds = s.cardBillLines().stream().filter(l -> Objects.equals(l.cardUsageId(), u.id())
                    && "MATCHED".equals(l.matchStatus()) && !Boolean.TRUE.equals(l.excludedFromStrategy()))
                    .map(CardBillLineRow::billId).distinct().toList();
            var matches = s.transactionMatches().stream().filter(m -> Objects.equals(m.cardUsageId(), u.id())
                    && "CONFIRMED".equals(m.matchStatus())).map(TransactionMatchRow::bankTransactionId).distinct().toList();
            var card = cards.get(u.cardId());
            Boolean consumption = u.consumptionIncluded();
            if ("CANCELLED".equals(u.status()) || "DUPLICATE".equals(u.dedupStatus())) consumption = false;
            if ("AMBIGUOUS".equals(u.dedupStatus()) || "UNKNOWN".equals(u.status())) consumption = null;
            // 카드 사용 자체는 신용카드 결제대금 또는 이미 매칭된 은행 출금과 중복하지 않는다.
            Boolean cashflow = card != null && "CREDIT".equals(card.cardType()) || !matches.isEmpty() ? Boolean.FALSE : null;
            return obj("transactionId", token("card_usage", u.id()), "cardId", token("card", u.cardId()),
                    "transactionDate", u.approvalDate(), "amount", u.amount(),
                    "billId", billIds.size() == 1 ? token("card_bill", billIds.getFirst()) : null,
                    "paymentType", card == null ? "UNKNOWN" : card.cardType(), "category", u.category(),
                    "reversalOfId", token("card_usage", u.reversalOfId()),
                    "matchedBankTransactionId", matches.size() == 1 ? token("bank_transaction", matches.getFirst()) : null,
                    "consumptionIncluded", consumption, "cashflowIncluded", cashflow);
        }

        Map<String, Object> debt(Map<String, Object> base) {
            return extend(base,
                    "loans", s.loans().stream().map(this::loan).toList(),
                    "loanSchedules", s.loanSchedules().stream().filter(x -> !x.dueDate().isAfter(c.comparisonEndDate()))
                            .map(x -> obj("scheduleId", token("loan_schedule", x.id()), "loanAccountId", token("loan", x.loanId()),
                                    "dueDate", x.dueDate(), "principalDue", x.principalDue(), "interestDue", x.interestDue(),
                                    "otherDue", x.otherDue(), "status", x.status(),
                                    "sourceIds", sources("loan_schedule", x.id(), "loan", x.loanId()))).toList(),
                    "loanRepayments", s.loanRepayments().stream().filter(x -> atOrBefore(x.transDate(), x.transAt()))
                            .filter(x -> "COMPLETED".equals(x.status()) && "REPAYMENT".equals(x.transactionType())
                                    && s.loanRepayments().stream().noneMatch(r -> Objects.equals(r.reversalOfId(), x.id())
                                            && "COMPLETED".equals(r.status()) && atOrBefore(r.transDate(), r.transAt())))
                            .map(x -> obj("repaymentId", token("loan_repayment", x.id()), "loanAccountId", token("loan", x.loanId()),
                                    "repaymentDate", x.transDate(), "principalAmount", x.principalAmount(), "interestAmount", x.interestAmount(),
                                    "feeAmount", x.prepaymentFeeAmount(), "totalAmount", x.amount(),
                                    "sourceIds", sources("loan_repayment", x.id(), "loan_schedule", x.scheduleId(),
                                            "bank_transaction", x.bankTransactionId()))).toList(),
                    "repaymentQuotes", s.loanRepaymentQuotes().stream().map(this::quote).toList(), "reanalysisRequest", null);
        }

        private Map<String, Object> loan(LoanRow x) {
            var t = terms.get(x.appliedTermsId());
            return obj("loanAccountId", token("loan", x.id()), "productId", t == null ? null : token("financial_product", t.productId()),
                    "appliedTermsId", token("product_terms", x.appliedTermsId()),
                    "repaymentAccountId", token("bank_account", x.repayAccountId()),
                    "originalLoanDate", x.originalLoanDate(), "originalLoanAmount", x.originalLoanAmount(), "renewedAt", x.renewedAt(),
                    "contractEventType", x.contractEventType(), "remainingPrincipal", x.remainingPrincipal(), "balanceAsOf", x.balanceAsOf(),
                    "interestRate", x.interestRate(), "interestRateType", x.interestRateType(), "interestRatePeriod", null,
                    "maturityDate", x.maturityDate(), "repaymentMethod", x.repaymentMethod(), "overdueAmount", x.overdueAmount(),
                    "partialRepaymentAllowed", x.partialRepaymentAllowed(), "minimumPartialRepayment", x.minimumPartialRepayment(),
                    "maximumPartialRepayment", x.maximumPartialRepayment(), "prepaymentFeeRate", x.prepaymentFeeRate(),
                    "feeExemptDate", x.feeExemptDate(), "exemptionLimitTotal", x.exemptionLimitTotal(), "exemptionLimitUsed", x.exemptionLimitUsed(),
                    "exemptionRemainingAmount", x.exemptionRemainingAmount(), "nextExemptionDate", x.nextExemptionDate(),
                    "exemptionRuleStatus", x.exemptionRuleStatus(), "appliedTermsSummary", termsSummary(t, x.status()),
                    "sourceIds", sources("loan", x.id(), "product_terms", x.appliedTermsId(), "finance_sync", x.syncId()));
        }

        private Map<String, Object> quote(LoanRepaymentQuoteRow x) {
            String status = x.verificationStatus();
            if (x.quoteValidUntil() == null || x.quoteValidUntil().isBefore(s.dataAsOf())) status = "UNKNOWN";
            else if (x.executionDate().isAfter(x.quoteValidUntil().atZoneSameInstant(KST).toLocalDate())) status = "PARTIAL";
            return obj("quoteId", token("loan_repayment_quote", x.id()), "loanAccountId", token("loan", x.loanId()),
                    "executionDate", x.executionDate(), "principalAmount", x.principalAmount(), "prepaymentFeeAmount", x.prepaymentFeeAmount(),
                    "accruedInterestAmount", x.accruedInterestAmount(), "settlementInterestAmount", x.settlementInterestAmount(),
                    "otherSettlementAmount", x.otherSettlementAmount(), "totalDebitAmount", x.totalDebitAmount(),
                    "comparisonEndDate", x.comparisonEndDate(), "comparisonInterestAmount", x.comparisonInterestAmount(),
                    "quoteAsOf", x.quoteAsOf(), "quoteValidUntil", x.quoteValidUntil(),
                    "quoteSource", x.quoteSource(), "verificationStatus", status,
                    "sourceIds", sources("loan_repayment_quote", x.id(), "loan", x.loanId()));
        }

        boolean loanAnalysisRequired() {
            if (s.lookupStatus("LOAN") != LookupStatus.SUCCESS) return true;
            if (s.loans().isEmpty()) {
                var list = s.financeSyncs().stream().filter(x -> "LOAN".equals(x.scope()) && "BANK-008".equals(x.endpointCode())).toList();
                return list.isEmpty() || list.stream().anyMatch(x -> !"SUCCESS".equals(x.lookupStatus())
                        || !Boolean.TRUE.equals(x.allPagesFetched()) || !Objects.equals(x.resultCount(), 0));
            }
            return s.loans().stream().anyMatch(x -> !Objects.equals(x.remainingPrincipal(), 0L) || !Objects.equals(x.overdueAmount(), 0L))
                    || s.loanSchedules().stream().anyMatch(x -> !"PAID".equals(x.status()));
        }

        Map<String, Object> savingInvestment(Map<String, Object> base) {
            var savingsTermIds = new HashSet<Long>();
            s.savingsContracts().forEach(x -> savingsTermIds.add(x.appliedTermsId()));
            var policies = s.securitiesHoldings().stream().map(SecuritiesHoldingRow::classificationPolicyVersion)
                    .filter(Objects::nonNull).distinct().toList();
            return extend(base, "savingsContracts", s.savingsContracts().stream().map(this::savingsContract).toList(),
                    "savingsDeposits", s.savingsDeposits().stream().filter(x -> atOrBefore(x.transactionDate(), x.transactionAt()))
                            .map(x -> obj("depositId", token("savings_deposit", x.id()), "savingsContractId", token("savings_contract", x.contractId()),
                                    "transactionDate", x.transactionDate(), "transactionType", x.transactionType(),
                                    "amount", x.amount(), "status", x.status(), "transferMethod", x.transferMethod(),
                                    "paidInCount", x.paidInCount(), "reversalOfId", token("savings_deposit", x.reversalOfId()))).toList(),
                    "savingsBenefits", s.savingsBenefits().stream().filter(b -> savingsTermIds.contains(b.termsId())).map(this::savingsBenefit).toList(),
                    "savingsBenefitProgress", s.savingsBenefitProgress().stream().map(x -> obj("progressId", token("savings_benefit_progress", x.id()),
                            "savingsContractId", token("savings_contract", x.contractId()), "benefitId", token("savings_benefit", x.benefitId()),
                            "recognitionStartDate", x.recognitionStartDate(), "recognitionEndDate", x.recognitionEndDate(), "deadline", x.deadline(),
                            "recognizedAmount", x.recognizedAmount(), "recognizedCount", x.recognizedCount(), "status", x.status(),
                            "sourceIds", sources("savings_benefit_progress", x.id(), "savings_benefit", x.benefitId(),
                                    "savings_contract", x.contractId()))).toList(),
                    "securitiesAccounts", s.securitiesAccounts().stream().filter(x -> "KRW".equals(x.currencyCode())).map(x ->
                            obj("accountId", token("securities_account", x.id()), "cashBalance", x.cashBalance(),
                                    "withdrawableAmount", x.withdrawableAmount(), "creditLoanAmount", x.creditLoanAmount(),
                                    "mortgageAmount", x.mortgageAmount(), "baseDate", x.baseDate(), "valuationAt", x.valuationAt(),
                                    "linkedBankAccountId", token("bank_account", x.linkedBankAccountId()), "isAccountLink", x.isAccountLink(), "isCma", x.isCma())).toList(),
                    "securitiesHoldings", s.securitiesHoldings().stream().filter(h -> s.securitiesAccounts().stream()
                                    .anyMatch(a -> a.id().equals(h.accountId()) && "KRW".equals(a.currencyCode())))
                            .map(this::holding).toList(),
                    "targetAssetRatio", targetRatio,
                    "assetScopeDescription", "원화 은행 계좌, 예적금, 증권 순수 예수금과 보유상품 평가액. 연결 계좌 및 이미 반영된 월급 중복 금지. 미연결·미확인 자산은 0원으로 확정하지 않음.",
                    "assetScopePolicyVersion", policies.size() == 1 ? policies.getFirst() : null,
                    "salaryIncludedInTotalAssets", true, "investmentProfile", null, "suitabilityStatus", "NOT_APPLICABLE",
                    "reanalysisRequest", null);
        }

        private Map<String, Object> savingsContract(SavingsContractRow x) {
            var t = terms.get(x.appliedTermsId());
            return obj("savingsContractId", token("savings_contract", x.id()),
                    "productId", t == null ? null : token("financial_product", t.productId()),
                    "appliedTermsId", token("product_terms", x.appliedTermsId()), "paymentAccountId", token("bank_account", x.paymentAccountId()),
                    "productName", x.productName(), "productType", x.productType(), "accumulationType", x.accumulationType(),
                    "subscribedAt", x.subscribedAt(), "maturityDate", x.maturityDate(), "balance", x.balance(), "balanceAsOf", x.balanceAsOf(),
                    "appliedBaseRate", x.appliedBaseRate(), "reportedOfferedRate", x.reportedOfferedRate(),
                    "requiredMonthlyAmount", x.requiredMonthlyAmount(), "plannedMonthlyAmount", x.plannedMonthlyAmount(),
                    "monthlyDepositLimit", x.monthlyDepositLimit(), "additionalDepositAllowed", x.additionalDepositAllowed(),
                    "catchUpAllowed", x.catchUpAllowed(), "missedCount", x.missedCount(), "contractLatePeriodRule", ruleText(t, "late_period_restriction"),
                    "taxType", x.taxType(), "taxRate", x.taxRate(), "maturityHandling", x.maturityHandling(),
                    "earlyTerminationRule", ruleText(t, "early_termination_rate_rule"), "interestCalculationRule", ruleText(t, "interest"),
                    "appliedTermsSummary", termsSummary(t, x.status()), "sourceIds", sources("savings_contract", x.id(),
                            "product_terms", x.appliedTermsId(), "finance_sync", x.syncId()));
        }

        private Map<String, Object> savingsBenefit(SavingsBenefitRow b) {
            return obj("benefitId", token("savings_benefit", b.id()), "appliedTermsId", token("product_terms", b.termsId()),
                    "conditionName", b.conditionName(), "conditionType", b.conditionType(), "thresholdAmount", b.thresholdAmount(),
                    "thresholdCount", b.thresholdCount(), "minimumEligibleAmount", b.minimumEligibleAmount(), "bonusRate", b.bonusRate(),
                    "bonusGroupCode", b.bonusGroupCode(), "groupBonusCap", b.groupBonusCap(), "totalBonusCap", b.totalBonusCap(),
                    "performancePeriodRule", b.performancePeriodRule(), "assessmentDateRule", b.assessmentDateRule(),
                    "bonusPrincipalScope", b.bonusPrincipalScope(), "bonusInterestPeriodRule", b.bonusInterestPeriodRule(),
                    "maturityRequired", b.maturityRequired(), "verificationStatus", b.verificationStatus(),
                    "sourceIds", sources("savings_benefit", b.id(), "product_terms", b.termsId()));
        }

        private Map<String, Object> holding(SecuritiesHoldingRow h) {
            var t = terms.get(h.appliedTermsId());
            return obj("holdingId", token("securities_holding", h.id()), "accountId", token("securities_account", h.accountId()),
                    "productCode", h.productCode(), "productName", h.productName(), "productType", h.productType(),
                    "fundClass", ruleText(t, "fund_class"), "riskGrade", h.riskGrade() == null ? null : h.riskGrade().toString(),
                    "valuationAmount", h.valuationAmount(), "valuationAt", h.valuationAt(), "baseDate", h.baseDate(),
                    "assetClass", h.assetClass(), "returnRate", null, "isExecution", h.isExecution(),
                    "sourceIds", sources("securities_holding", h.id(), "product_terms", h.appliedTermsId(), "finance_sync", h.syncId()));
        }

        Map<String, Object> supervisorBase(Map<String, Object> base) {
            return extend(base, "targetAssetRatio", targetRatio, "originalRecommendation", null,
                    "customerEdits", List.of(), "reanalysisRequest", null);
        }

        private Map<String, Object> rules(ProductTermsRow t) {
            if (t == null) return Map.of();
            return rules.computeIfAbsent(t.id(), id -> json.readObject(t.rulesJson()));
        }

        private String ruleText(ProductTermsRow t, String key) {
            Object value = rules(t).get(key);
            if (value == null) return null;
            return value instanceof String text ? text : json.writeJson(value);
        }

        /** 약정의 필요한 정책 필드만 전달한다. 원본 전체·고객 식별자·응답 로그는 전달하지 않는다. */
        private String termsSummary(ProductTermsRow t, String contractStatus) {
            if (t == null) return null;
            var summary = obj("verificationStatus", t.verificationStatus(), "contractStatus", contractStatus,
                    "effectiveFrom", t.effectiveFrom(), "effectiveTo", t.effectiveTo());
            var selected = new LinkedHashMap<String, Object>();
            for (String key : List.of("source", "interest", "interest_rate", "prepayment_fee_rate",
                    "annual_exemption_limit", "annual_exemption_reset", "reset_rule_verified", "quote_source",
                    "exemption_rule_status", "annual_fee_exemption", "common_early_repayment_fee", "quote_required",
                    "base_rate", "monthly_limit", "monthly_deposit_limit", "accumulation_type",
                    "auto_transfer_count_threshold", "auto_transfer_bonus_rate", "recognition_rules_unconfirmed",
                    "maturity_required_for_bonus", "actual_preferential_conditions", "late_period_restriction",
                    "early_termination_rate_rule", "automatic_transfer_common", "benefit_recognition", "unverified")) {
                if (rules(t).containsKey(key)) selected.put(key, rules(t).get(key));
            }
            summary.put("rules", selected);
            return json.writeJson(summary);
        }

        private boolean atOrBefore(LocalDate date, OffsetDateTime at) {
            return date != null && !date.isAfter(analysisDate) && (at == null || !at.isAfter(s.dataAsOf()));
        }

        private boolean salaryCandidate(BankTransactionRow t) {
            return "SALARY".equals(t.category()) && "IN".equals(t.direction()) && t.amount() > 0
                    && "CONFIRMED".equals(t.classificationStatus()) && "CONFIRMED".equals(t.dedupStatus())
                    && t.reversalOfId() == null;
        }

        private LookupStatus lookup(Long syncId, String scope) {
            var state = s.lookupStatus(scope);
            if (state != LookupStatus.SUCCESS) return state;
            var r = syncs.get(syncId);
            if (r == null) return LookupStatus.PARTIAL;
            var actual = LookupStatus.valueOf(r.lookupStatus());
            return actual == LookupStatus.SUCCESS && !Boolean.TRUE.equals(r.allPagesFetched()) ? LookupStatus.PARTIAL : actual;
        }

        private static LookupStatus merge(LookupStatus a, LookupStatus b) {
            if (a == b) return a;
            if (a == LookupStatus.SUCCESS || b == LookupStatus.SUCCESS || a == LookupStatus.PARTIAL || b == LookupStatus.PARTIAL) {
                return LookupStatus.PARTIAL;
            }
            return LookupStatus.FAILED;
        }

        private String token(String kind, Long id) { return tokens.id(kind, id); }
        private List<String> sources(Object... pairs) { return tokens.sources(pairs); }
        private static LocalDate effectiveDate(PlannedCashflowRow p) {
            return p.expectedProcessingDate() == null ? p.scheduledDate() : p.expectedProcessingDate();
        }
        private static <T> Map<Long, T> index(List<T> items, Function<T, Long> id) {
            var map = new HashMap<Long, T>();
            items.forEach(x -> map.put(id.apply(x), x));
            return map;
        }
    }

    private static BusinessException invalid(String message) { return new BusinessException(ErrorCode.INVALID_INPUT, message); }

    private static Map<String, Object> obj(Object... pairs) {
        var result = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) {
            Object value = pairs[i + 1];
            if (value instanceof LocalDate d) value = d.toString();
            if (value instanceof OffsetDateTime d) value = d.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
            result.put((String) pairs[i], value);
        }
        return result;
    }

    private static Map<String, Object> extend(Map<String, Object> base, Object... pairs) {
        var result = new LinkedHashMap<>(base);
        result.putAll(obj(pairs));
        return result;
    }
}


