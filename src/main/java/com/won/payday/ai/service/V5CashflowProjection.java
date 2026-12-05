package com.won.payday.ai.service;

import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.BankAccountRow;
import com.won.payday.ai.dto.FinancialSnapshot.BankTransactionRow;
import com.won.payday.ai.dto.FinancialSnapshot.CardBillRow;
import com.won.payday.ai.dto.FinancialSnapshot.CardRow;
import com.won.payday.ai.dto.FinancialSnapshot.CardUsageRow;
import com.won.payday.ai.dto.FinancialSnapshot.PlannedCashflowRow;
import com.won.payday.ai.service.LivingCashflowCalculator.Account;
import com.won.payday.ai.service.LivingCashflowCalculator.ConfirmedVariablePlan;
import com.won.payday.ai.service.LivingCashflowCalculator.Cycle;
import com.won.payday.ai.service.LivingCashflowCalculator.Flow;
import com.won.payday.ai.service.LivingCashflowCalculator.Kind;
import com.won.payday.ai.service.LivingCashflowCalculator.Scenario;
import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.LocalDate;
import java.time.YearMonth;
import com.won.payday.ai.dto.FinancialSnapshot.ExpenseScheduleRow;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import static com.won.payday.ai.service.V5ReservationProjection.row;

/**
 * #4의 검증된 분류 결과와 #24의 같은 고객/버전 가명표를 생활비 계산에 연결한다.
 * #16~#18, #54에서 확인한 서버 자료만 받으며 API 요청으로 직접 역직렬화하지 않는다.
 */
@Component
@RequiredArgsConstructor
public class V5CashflowProjection {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final LivingCashflowCalculator calculator;
    private final V5RequestAssembler assembler;

    /**
     * 같은 소유 세션에서 확인한 입력. 자유재원은 이번 급여 및 목적성 확보금을 제외한 금액이다.
     * 미확인 계좌는 map에서 생략하며, 검증된 0원은 0으로 명시한다.
     * history/schedulesComplete는 조회 범위와 정규화 완료를 서버가 확인한 결과다.
     * variableFlowIds는 예정 지출 중 관측 변동생활비와 같은 범위임을 확인한 지출이다.
     */
    public record VerifiedInputs(LocalDate nextPayday, LocalDate residualVariableDay,
                                 List<Decision> decisions, Map<Long, Long> confirmedPriorFree,
                                 Set<Long> variableFlowIds, Set<Long> verifiedInflowIds,
                                 boolean historyComplete, boolean schedulesComplete,
                                 Optional<V5ReservationProjection.SyntheticScope> synthetic,
                                 Set<Long> verifiedSecuritiesFlowIds) {
        public VerifiedInputs(LocalDate nextPayday, LocalDate residualVariableDay,
                              List<Decision> decisions, Map<Long, Long> confirmedPriorFree,
                              Set<Long> variableFlowIds, Set<Long> verifiedInflowIds,
                              boolean historyComplete, boolean schedulesComplete,
                              Optional<V5ReservationProjection.SyntheticScope> synthetic) {
            this(nextPayday, residualVariableDay, decisions, confirmedPriorFree, variableFlowIds,
                    verifiedInflowIds, historyComplete, schedulesComplete, synthetic, Set.of());
        }

        public VerifiedInputs {
            decisions = List.copyOf(decisions);
            confirmedPriorFree = Map.copyOf(confirmedPriorFree);
            variableFlowIds = Set.copyOf(variableFlowIds);
            verifiedInflowIds = Set.copyOf(verifiedInflowIds);
            Objects.requireNonNull(synthetic);
            verifiedSecuritiesFlowIds = Set.copyOf(verifiedSecuritiesFlowIds);
        }
        @Override public String toString() { return "CashflowInputs[redacted]"; }
    }

    /**
     * 공통 fact_pack의 생활비 부분. 대출·저축·자산 계산 및 최종 검증과 결합하는 것은 #21 범위다.
     * mandatoryNeed에는 생활비가 이미 포함되므로 다른 서비스가 생활비를 다시 더하지 않는다.
     */
    public record Projection(LivingCashflowCalculator.Result calculation, Map<String, Object> factFields,
                             List<Map<String, Object>> forecasts, List<Map<String, Object>> existingFunds,
                             List<Map<String, Object>> obligations, List<Map<String, Object>> optionalSavings,
                             List<Map<String, Object>> unknowns,
                             String forecastPolicyRef, boolean selectedPrincipalOnly, List<Flow> normalizedFlows) {
        public Projection {
            normalizedFlows = List.copyOf(normalizedFlows);
        }
        public Projection(LivingCashflowCalculator.Result calculation, Map<String, Object> factFields,
                          List<Map<String, Object>> forecasts, List<Map<String, Object>> existingFunds,
                          List<Map<String, Object>> obligations, List<Map<String, Object>> optionalSavings,
                          List<Map<String, Object>> unknowns, String forecastPolicyRef, boolean selectedPrincipalOnly) {
            this(calculation, factFields, forecasts, existingFunds, obligations, optionalSavings,
                    unknowns, forecastPolicyRef, selectedPrincipalOnly, List.of());
        }
        // 이전 독립 검산/호출 형태를 보존한다. 운영 projection은 아래에서 명시적으로 정책을 설정한다.
        public Projection(LivingCashflowCalculator.Result calculation, Map<String, Object> factFields,
                          List<Map<String, Object>> forecasts, List<Map<String, Object>> existingFunds,
                          List<Map<String, Object>> obligations, List<Map<String, Object>> optionalSavings,
                          List<Map<String, Object>> unknowns, String forecastPolicyRef) {
            this(calculation, factFields, forecasts, existingFunds, obligations, optionalSavings,
                    unknowns, forecastPolicyRef, false);
        }

        @Override public String toString() { return "CashflowProjection[redacted]"; }
    }

    public Projection project(V5RequestAssembler.Scope scope, FinancialSnapshot snapshot, long salaryId,
                              long budget, V5References refs, VerifiedInputs verified) {
        return project(scope, snapshot, salaryId, budget, refs, verified, Optional.empty());
    }

    /**
     * #21에서 공통 질문의 답·권한·버전을 확인하고 전체 변동 생활비로 정규화한 후 재호출한다.
     * 미확인 답변 및 캐릭터의 개별 선호를 공통 전망에 반영하지 않는다.
     */
    public Projection project(V5RequestAssembler.Scope scope, FinancialSnapshot snapshot, long salaryId,
                              long budget, V5References refs, VerifiedInputs verified,
                              Optional<ConfirmedVariablePlan> confirmedPlan) {
        Objects.requireNonNull(confirmedPlan);
        var funds = assembler.existingFunds(scope, snapshot, salaryId, refs, verified.synthetic());
        confirmedPlan.ifPresent(plan -> {
            Set<String> confirmedEvidenceIds = new HashSet<>();
            for (var evidence : refs.evidenceRows()) {
                if ("CUSTOMER_CONFIRMED".equals(evidence.get("source_type"))
                        && "confirmed".equals(evidence.get("certainty"))) {
                    confirmedEvidenceIds.add((String) evidence.get("evidence_id"));
                }
            }
            if (!confirmedEvidenceIds.containsAll(plan.evidenceIds()))
                throw new IllegalStateException("고객 선택의 동일 분석 버전 확인 근거 없음");
        });
        var bank = index(snapshot.bankAccounts(), BankAccountRow::id);
        var transactions = index(snapshot.bankTransactions(), BankTransactionRow::id);
        var card = index(snapshot.cards(), CardRow::id);
        var usage = index(snapshot.cardUsages(), CardUsageRow::id);
        var planned = index(snapshot.plannedCashflows(), PlannedCashflowRow::id);
        var bills = index(snapshot.cardBills(), CardBillRow::id);
        var salary = transactions.get(salaryId);
        if (salary == null || !V5ReservationProjection.isSalary(salary))
            throw new IllegalStateException("검증된 급여 없음");
        if (budget <= 0 || budget > salary.amount())
            throw new BusinessException(ErrorCode.INVALID_INPUT, "선택 원금은 실제 급여 이하여야 합니다.");
        var asOf = snapshot.dataAsOf().atZoneSameInstant(SEOUL).toLocalDate();
        if (verified.nextPayday() == null || !verified.nextPayday().isAfter(asOf)
                || salary.transDate().isAfter(asOf))
            throw new IllegalStateException("급여 주기 기준일 오류");

        List<String> reasons = new ArrayList<>();
        if (snapshot.lookupStatus("BANK") != LookupStatus.SUCCESS
                || snapshot.lookupStatus("CARD") != LookupStatus.SUCCESS
                || !verified.historyComplete()) reasons.add("은행·카드 거래의 완료 급여 주기 조회 범위 미확인");
        if (!verified.schedulesComplete()) reasons.add("정기지출 및 예정 지급 범위 미확인");
        if (snapshot.lookupStatus("LOAN") != LookupStatus.SUCCESS)
            reasons.add("대출 필수 납부 조회 범위 미확인");
        if (funds.unresolved()) reasons.add("기존 목적성 확보금 확인 필요");

        var settings = snapshot.paydaySettings().stream()
                .filter(s -> Objects.equals(s.salaryAccountId(), salary.accountId())).toList();
        if (settings.size() != 1) throw new IllegalStateException("급여계좌 설정 불일치");
        Long livingId = settings.getFirst().livingAccountId();
        if (livingId == null) reasons.add("생활비 계좌 미설정");
        else if (!bank.containsKey(livingId)) throw new IllegalStateException("생활비 계좌 소유권 불일치");

        // 첫 급여 MVP: 이전 계획의 미실행 재원 연계는 범위 밖이다.

        Map<String, Long> reservedByAccount = new HashMap<>();
        Map<String, Long> reservedByFlow = new HashMap<>();
        Map<String, List<String>> fundEvidenceByFlow = new HashMap<>();
        Set<String> conditionalFlows = new HashSet<>();
        for (var entry : funds.earmarks()) {
            Long amount = funds.recognizedByRef().get(entry.get("earmark_ref"));
            if (amount == null) continue;
            String accountRef = (String) entry.get("account_ref");
            String flowRef = (String) entry.get("obligation_ref");
            reservedByAccount.merge(accountRef, amount, Math::addExact);
            if (flowRef != null) {
                reservedByFlow.merge(flowRef, amount, Math::addExact);
                var ids = fundEvidenceByFlow.computeIfAbsent(flowRef, k -> new ArrayList<>());
                for (Object ev : (List<?>) entry.get("evidence_refs")) ids.add((String) ev);
                if ("conditional".equals(entry.get("certainty"))) conditionalFlows.add(flowRef);
            }
        }

        History history = cycles(snapshot, salary, asOf, refs, verified.decisions(), transactions, card, usage, reasons);
        String salaryRef = refs.ref("transaction", salary.id());
        var salaryEv = refs.evidence(salaryRef, "MOCK_BANK", refs.day(salary.transDate()), "confirmed", "선택한 급여 입금");
        Set<Long> neededAccounts = new LinkedHashSet<>();
        neededAccounts.add(salary.accountId());
        if (livingId != null) neededAccounts.add(livingId);

        Map<Long, Long> paidByFlow = matchedPayments(snapshot, transactions, planned, asOf, reasons);
        Map<Long, PlannedCashflowRow> billFlows = new HashMap<>();
        Set<String> occurrenceKeys = new HashSet<>();
        Set<Long> representedExpenses = new HashSet<>();
        Set<Long> representedLoans = new HashSet<>();
        var expenses = index(snapshot.expenseSchedules(), FinancialSnapshot.ExpenseScheduleRow::id);
        List<Flow> flows = new ArrayList<>();
        List<Map<String, Object>> obligations = new ArrayList<>();
        List<Map<String, Object>> optionalSavings = new ArrayList<>();
        // 별도 필수 투자로 검산하는 증권 정기이체만 생활비 전망에서 제외한다.
        for (Long id : verified.verifiedSecuritiesFlowIds()) {
            var f = planned.get(id);
            if (f == null || !"AUTO_TRANSFER".equals(f.sourceKind()) || !"OUT".equals(f.direction())
                    || !"SCHEDULED".equals(f.status()) || !"CONFIRMED".equals(f.certainty())
                    || f.autoTransferId() == null || f.savingsContractId() != null || f.expenseScheduleId() != null
                    || f.cardBillId() != null || f.loanScheduleId() != null || f.paymentAccountId() == null
                    || f.amount() == null || f.amount() <= 0 || f.matchedTransactionId() != null || f.processedAt() != null
                    || f.expectedProcessingDate() == null || f.expectedProcessingDate().isBefore(asOf)
                    || !f.expectedProcessingDate().isBefore(verified.nextPayday()) || paidByFlow.containsKey(id))
                throw new IllegalStateException("검증된 증권 정기이체 원천 불일치");
        }
        List<PlannedCashflowRow> customerOverrides = new ArrayList<>();
        for (var f : snapshot.plannedCashflows()) {
            if ("CANCELLED".equals(f.status())) continue;
            if (f.occurrenceKey() == null || !occurrenceKeys.add(f.occurrenceKey()))
                throw new IllegalStateException("예정 지급 원천 키 중복");
            if (verified.verifiedSecuritiesFlowIds().contains(f.id())) continue;
            if (f.cardBillId() != null) {
                if (!bills.containsKey(f.cardBillId()) || billFlows.putIfAbsent(f.cardBillId(), f) != null)
                    throw new IllegalStateException("카드 예정 지급 연결 오류");
                continue; // 청구서의 미납액만 한 번 계산한다.
            }
            if (f.expenseScheduleId() != null && !expenses.containsKey(f.expenseScheduleId()))
                throw new IllegalStateException("예정 지출 원천 없음");
            if (f.expenseScheduleId() != null && f.expectedProcessingDate() != null
                    && f.expectedProcessingDate().isBefore(verified.nextPayday())
                    && (!f.expectedProcessingDate().isBefore(asOf) || !"PAID".equals(f.status())))
                representedExpenses.add(f.expenseScheduleId());
            if (f.loanScheduleId() != null && f.expectedProcessingDate() != null
                    && f.expectedProcessingDate().isBefore(verified.nextPayday()))
                representedLoans.add(f.loanScheduleId());
            if ("IN".equals(f.direction())) continue;
            LocalDate due = f.expectedProcessingDate();
            if (due != null && !due.isBefore(verified.nextPayday())) continue;
            if ("PAID".equals(f.status())) {
                if (f.amount() == null || !Objects.equals(f.amount(), paidByFlow.get(f.id())))
                    reasons.add("완료 예정 지급의 실제 납부 연결 확인 필요");
                continue;
            }
            if (f.expenseScheduleId() != null && expenses.get(f.expenseScheduleId()).paymentCardId() != null) {
                // 카드 이용과 은행 결제일 지급을 두 번 넣지 않는다.
                // 예정 지급과 청구서의 포함 관계가 확인된 정규화 결과가 필요하다.
                reasons.add("카드 정기지출과 청구서의 중복 포함 여부 확인 필요");
                continue;
            }
            var expense=f.expenseScheduleId()==null?null:expenses.get(f.expenseScheduleId());
            if(expense!=null && expense.originCashflowId()!=null) {
                if(terminalOverride(expense,planned)) continue;
                customerOverrides.add(f);
                continue;
            }
            Kind kind = kind(f, verified, expense);
            if (kind == null) {
                reasons.add("예정 지급의 용도 미확인");
                continue;
            }
            if (kind == Kind.OPTIONAL_SAVING) {
                // 선택적 적금 유지는 #56에서 비교한다. 필수 생활비로 승격하지 않는다.
                addFlow(flows, obligations, f, expense, kind, due, paidByFlow.get(f.id()),
                        reservedByFlow, fundEvidenceByFlow, conditionalFlows, refs, reasons, asOf);
                Flow optional = flows.getLast();
                optionalSavings.add(obligation(optional, "SAVING_CONTRACT", refs.ref("saving", f.savingsContractId()), refs));
                continue;
            }
            if (f.paymentAccountId() != null) neededAccounts.add(f.paymentAccountId());
            addFlow(flows, obligations, f, expense, kind, due, paidByFlow.get(f.id()),
                    reservedByFlow, fundEvidenceByFlow, conditionalFlows, refs, reasons, asOf);
        }
        // 활성 정기지출/미완료 대출 일정이 예정 지급에서 누락된 경우 0원으로 간주하지 않는다.
        for (var e : snapshot.expenseSchedules()) {
            if (!Boolean.TRUE.equals(e.active()) || terminalOverride(e,planned)) continue;
            if (e.startDate() != null && !e.startDate().isBefore(verified.nextPayday())
                    || e.endDate() != null && e.endDate().isBefore(asOf)
                    || e.expenseDate() != null && (e.expenseDate().isBefore(asOf)
                    || !e.expenseDate().isBefore(verified.nextPayday()))) continue;
            // 이미 확인한 다음 예정일이 급여 주기 밖이면 그 주기에서 지출을 새로 만들지 않는다.
            boolean laterKnown = snapshot.plannedCashflows().stream()
                    .anyMatch(f -> isKnownLaterExpense(e, f, asOf, verified.nextPayday(), planned));
            if (!representedExpenses.contains(e.id()) && !laterKnown) reasons.add("활성 지출의 예정 지급 연결 미확인");
        }
        for (var loan : snapshot.loanSchedules()) {
            if (loan.dueDate() != null && loan.dueDate().isBefore(verified.nextPayday())
                    && !"PAID".equals(loan.status()) && !representedLoans.contains(loan.id()))
                reasons.add("대출 납부 일정 연결 미확인");
        }
        for (var b : snapshot.cardBills()) {
            var f = billFlows.get(b.id());
            LocalDate due = f == null ? b.paymentDueDate() : f.expectedProcessingDate();
            if (due != null && !due.isBefore(verified.nextPayday())) continue;
            if ("PAID".equals(b.status()) && Objects.equals(b.unpaidAmount(), 0L)) continue;
            if (b.settlementAccountId() != null) neededAccounts.add(b.settlementAccountId());
            String ref = refs.ref("bill", b.id());
            String flowRef = f == null ? ref : refs.ref("flow", f.id());
            Long remaining = cardRemaining(b);
            if (f != null && (!Objects.equals(f.paymentAccountId(), b.settlementAccountId())
                    || !"OUT".equals(f.direction()) || "CANCELLED".equals(f.status())))
                throw new IllegalStateException("청구서와 예정 지급 계좌 불일치");
            if (remaining != null && f != null && f.amount() != null
                    && remaining > f.amount()) {
                remaining = null;
                reasons.add("카드 청구액과 예정 지급액 대조 필요");
            }
            long reserved = reservedByFlow.getOrDefault(flowRef, 0L);
            if (remaining != null && reserved > remaining) {
                remaining = null;
                reasons.add("카드 미납액보다 기존 확보금이 큼");
            }
            if (remaining == null || due == null || b.settlementAccountId() == null)
                reasons.add("카드 청구·미납 포함 여부 또는 결제일 미확인");
            String certainty = remaining == null ? "unknown" :
                    conditionalFlows.contains(flowRef) ? "conditional" :
                    "ESTIMATED".equals(b.status()) ? "estimated" : "confirmed";
            List<String> evidence = new ArrayList<>(refs.evidence(ref,
                    remaining == null ? "UNKNOWN" : "MOCK_CARD", refs.day(b.asOf()), certainty, "카드 청구 및 미납"));
            evidence.addAll(fundEvidenceByFlow.getOrDefault(flowRef, List.of()));
            String accountRef = accountRef(refs, bank, b.settlementAccountId());
            // wire 의무에 총 청구와 이미 지급한 금액을 별도 표시한다.
            Long paid = remaining == null ? null : b.paidAmount();
            Long gross = remaining == null ? null : Math.addExact(remaining, paid);
            var flow = new Flow(flowRef, accountRef, effectiveDay(due, asOf), Kind.CARD,
                    gross, paid, remaining == null ? null : reserved, certainty, evidence);
            flows.add(flow);
            obligations.add(obligation(flow, "CARD", ref, refs));
        }

        // 미청구분은 확인된 청구서와 연결된 이용 건을 다시 합산하지 않는다.
        Set<Long> billedUsages = new HashSet<>();
        snapshot.cardBillLines().forEach(line -> {
            if (line.cardUsageId() != null) {
                billedUsages.add(line.cardUsageId());
                if (!"MATCHED".equals(line.matchStatus())) reasons.add("카드 청구 상세 매칭 미확인");
            }
        });
        for (CardUsageRow u : snapshot.cardUsages()) {
            if (billedUsages.contains(u.id()) || !"APPROVED".equals(u.status())) continue;
            CardRow c = card.get(u.cardId());
            if (c == null) throw new IllegalStateException("카드 소유권 불일치");
            if (!"CREDIT".equals(c.cardType())) continue;
            if (u.expectedPaymentDate() == null) {
                // 현재 미청구 금액·결제일은 미확인일 수 있다. 이전에 청구된 내역과 구분한다.
                if (u.unbilledAmount() != null && u.unbilledAmount() > 0
                        || u.approvalDate() != null && !u.approvalDate().isBefore(salary.transDate()))
                    reasons.add("미청구 카드 이용의 결제일 미확인");
                continue;
            }
            if (!u.expectedPaymentDate().isBefore(verified.nextPayday())) continue;
            if (c.settlementAccountId() != null) neededAccounts.add(c.settlementAccountId());
            if (u.unbilledAmount() == null || c.settlementAccountId() == null) reasons.add("미청구 금액 확인 필요");
            String ref = refs.ref("card-usage", u.id());
            String certainty = u.unbilledAmount() == null ? "unknown" : "estimated";
            var ev = refs.evidence(ref, u.unbilledAmount() == null ? "UNKNOWN" : "MOCK_CARD",
                    refs.day(u.approvalDate()), certainty, "미청구 카드 결제 전망");
            var flow = new Flow(ref, accountRef(refs, bank, c.settlementAccountId()),
                    effectiveDay(u.expectedPaymentDate(), asOf), Kind.CARD, u.unbilledAmount(), 0L, 0L,
                    certainty, ev);
            flows.add(flow);
            obligations.add(obligation(flow, "CARD", ref, refs));
        }

        // 고객이 기존 금융 일정을 수정해도 실제 청구·약정 원천을 덮어쓰지 않는다.
        for(var f : customerOverrides) {
            var e=expenses.get(f.expenseScheduleId());
            var origin=planned.get(e.originCashflowId());
            if(origin==null || origin.expenseScheduleId()!=null || !"OUT".equals(origin.direction())
                    || !Set.of("LOAN","CARD","AUTO_TRANSFER","SAVINGS").contains(origin.sourceKind())
                    || !"SCHEDULED".equals(origin.status()) || !Boolean.TRUE.equals(e.active())
                    || !Objects.equals(e.amount(),f.amount()) || !Objects.equals(e.paymentAccountId(),f.paymentAccountId())
                    || f.paymentAccountId()==null || f.amount()==null
                    || f.expectedProcessingDate()==null || !"SCHEDULED".equals(f.status())) {
                reasons.add("고객 수정 정기지출의 원천 일정 확인 필요");
                continue;
            }
            String sourceRef=refs.ref("flow",origin.id());
            int idx=-1;
            for(int n=0;n<flows.size();n++) if(sourceRef.equals(flows.get(n).ref())) {idx=n;break;}
            Flow original=idx<0?null:flows.get(idx);
            if(original==null && origin.expectedProcessingDate()!=null && origin.expectedProcessingDate().isBefore(verified.nextPayday())) {
                reasons.add("고객 수정 정기지출의 원천 금액 확인 필요");
                continue;
            }
            LocalDate day=effectiveDay(f.expectedProcessingDate(),asOf);
            String accountRef=refs.ref("bank",f.paymentAccountId());
            long amount=f.amount();
            long reserved=reservedByFlow.getOrDefault(refs.ref("flow",f.id()),0L);
            var customerEvidence=refs.evidence(refs.ref("expense",e.id()),"CUSTOMER_CONFIRMED",refs.day(day),"estimated",
                    "고객 수정 정기지출 전망 (금융기관 약정 변경 아님)");
            // 계약 의무는 최소 실제 금액과 실제 날짜를 유지한다. 같은 원천의 더 큰 예상액만 추가 확보한다.
            if(original!=null && original.kind().mandatory()) {
                if(original.amountKrw()==null || original.newRequiredKrw()==null || original.day()==null) {
                    reasons.add("원천 의무가 미확인되어 고객 예상액으로 대체할 수 없음");
                    continue;
                }
                if(Objects.equals(accountRef,original.accountRef()) && day.isBefore(original.day())) {
                    var ev=new ArrayList<>(original.evidenceIds());
                    ev.addAll(customerEvidence);
                    // 날짜순 자유재원 전망만 앞당긴다. 실제 의무 wire 및 대출 계산의 날짜는 원천 그대로 둔다.
                    flows.set(idx,new Flow(original.ref(),original.accountRef(),day,original.kind(),original.amountKrw(),
                        original.paidKrw(),original.existingKrw(),
                        "confirmed".equals(original.certainty())?"estimated":original.certainty(),ev));
                }
                amount=Math.max(0L,Math.subtractExact(amount,original.amountKrw()));
            } else if("SAVINGS".equals(origin.sourceKind())
                    || "AUTO_TRANSFER".equals(origin.sourceKind()) && origin.savingsContractId()!=null) {
                // 원천이 다음 급여일 이후여도 동일 원천의 확인된 납입/확보금은 한 번만 차감한다.
                Long paid=original!=null?original.paidKrw():paidByFlow.get(origin.id());
                if(original==null && paid==null && origin.matchedTransactionId()==null && origin.processedAt()==null) paid=0L;
                Long existing=original!=null?original.existingKrw():reservedByFlow.getOrDefault(sourceRef,0L);
                if(paid==null || existing==null || origin.amount()==null || paid>origin.amount()
                        || existing>origin.amount()-paid
                        || existing>0 && !Objects.equals(origin.paymentAccountId(),f.paymentAccountId())) {
                    reasons.add("고객 수정 저축 일정의 기존 확보금·출금계좌 확인 필요");
                    continue;
                }
                amount=Math.max(0L,Math.subtractExact(amount,Math.addExact(paid,existing)));
                if(original!=null) {
                    flows.remove(idx);
                    optionalSavings.removeIf(o->sourceRef.equals(o.get("obligation_ref")));
                }
                customerEvidence=new ArrayList<>(customerEvidence);
                customerEvidence.addAll(fundEvidenceByFlow.getOrDefault(sourceRef,List.of()));
            }
            if(amount==0L && reserved==0L) continue;
            if(reserved>amount) {
                reasons.add("고객 수정 정기지출의 확보금이 예상액보다 큼");
                continue;
            }
            neededAccounts.add(f.paymentAccountId());
            var evidence=customerEvidence;
            Kind extraKind="CARD".equals(e.purpose())?Kind.CARD:Kind.OTHER_REQUIRED;
            var extra=new Flow(refs.ref("flow",f.id()),accountRef,day,extraKind,amount,0L,reserved,"estimated",evidence);
            flows.add(extra);
            obligations.add(obligation(extra,extraKind==Kind.CARD?"CARD":"OTHER",refs.ref("expense",e.id()),refs));
        }

        for (var id : verified.variableFlowIds()) {
            var f = planned.get(id);
            if (f == null || !"EXPENSE".equals(f.sourceKind()) || f.expenseScheduleId()==null
                    || !expenses.containsKey(f.expenseScheduleId())
                    || !"LIVING".equals(expenses.get(f.expenseScheduleId()).purpose())
                    || expenses.get(f.expenseScheduleId()).originCashflowId()!=null)
                throw new IllegalStateException("변동생활비 예정 지출 범위 오류");
        }
        for (var id : verified.verifiedInflowIds()) {
            var f = planned.get(id);
            if (f == null || !"IN".equals(f.direction()) || !"CONFIRMED".equals(f.certainty()))
                throw new IllegalStateException("확정 유입 범위 오류");
        }
        List<Account> accounts = new ArrayList<>();
        for (Long id : neededAccounts) {
            var a = bank.get(id);
            if (a == null) throw new IllegalStateException("현금흐름 계좌 소유권 불일치");
            String ref = refs.ref("bank", id);
            boolean known = "KRW".equals(a.currencyCode()) && "ACTIVE".equals(a.accountStatus())
                    && a.balanceAsOf() != null && !a.balanceAsOf().isAfter(scope.asOf())
                    && snapshot.lookupStatus("BANK") == LookupStatus.SUCCESS;
            // #24와 같은 원천 근거를 사용하여 가명표 내 중복 정의를 방지한다.
            var ev = refs.evidence(ref, known ? "MOCK_BANK" : "UNKNOWN", refs.day(a.balanceAsOf()),
                    known ? "confirmed" : "unknown", "입출금 계좌 조회");
            // 잔액 자체는 조회·실행 검증에만 이용한다. 선택 원금 밖의 돈은 생활비 재원 0원.
            Long free = known && Boolean.FALSE.equals(a.isMinus()) ? 0L : null;
            if (free == null) reasons.add("전망 계좌 조회·통화·상태 미확인");
            List<String> accountEvidence = new ArrayList<>(ev);
            if (Objects.equals(id, salary.accountId())) accountEvidence.addAll(salaryEv);
            accounts.add(new Account(ref, free, accountEvidence));
        }
        var calculation = calculator.calculate(new LivingCashflowCalculator.Input(asOf, verified.nextPayday(), budget,
                livingId == null ? null : refs.ref("bank", livingId), verified.residualVariableDay(),
                accounts, history.completed(), flows, history.spent(), history.currentEvidence(),
                funds.earmarks().stream().anyMatch(f -> "conditional".equals(f.get("certainty"))), reasons),
                confirmedPlan);
        List<Map<String, Object>> unknowns = new ArrayList<>(funds.unknowns());
        if (calculation.unresolved()) {
            unknowns.add(row("ref", salaryRef, "reason", String.join("; ", calculation.unknownReasons()),
                    "evidence_ids", calculation.baseline().evidenceIds().isEmpty()
                            ? salaryEv : calculation.baseline().evidenceIds()));
        }
        var baseline = calculation.baseline();
        // 전체 선택 가능액과 최종 의무 합계는 #55/#56/#21에서 추가 검증한다.
        var facts = row("allocation_budget_krw", budget,
                "baseline_cash_need_krw", baseline.newLivingNeedKrw(),
                "mandatory_need_krw", baseline.mandatoryNeedKrw(),
                "shortfall_krw", baseline.budgetShortfallKrw(),
                "first_shortfall_day", refs.day(baseline.firstBudgetShortfall()));
        return new Projection(calculation, facts,
                List.of(wireForecast(baseline, refs, confirmedPlan.isPresent()),
                        wireForecast(calculation.upper(), refs, confirmedPlan.isPresent())),
                funds.existingFunds(), List.copyOf(obligations), List.copyOf(optionalSavings),
                List.copyOf(unknowns), LivingCashflowCalculator.POLICY, verified.synthetic().isEmpty(), List.copyOf(flows));
    }

    /** 원천 및 공통 전망은 그대로 두고 이 역할의 별도 금융 계산에만 사용할 투영을 만든다. */
    static Projection localReduction(Projection common,V5References refs) {
        var alternative=common.calculation().reduction();
        if(alternative==null || common.calculation().unresolved() || !common.selectedPrincipalOnly())
            return null;
        var scenario=alternative.scenario();
        var money=new LinkedHashMap<>(common.factFields());
        money.put("baseline_cash_need_krw",scenario.newLivingNeedKrw());
        money.put("mandatory_need_krw",scenario.mandatoryNeedKrw());
        money.put("shortfall_krw",scenario.budgetShortfallKrw());
        money.put("first_shortfall_day",refs.day(scenario.firstBudgetShortfall()));
        var forecast=new LinkedHashMap<>(wireForecast(scenario,refs,false));
        forecast.put("description","두지의 조건부 변동생활비 절감 전제에 따른 전망. 실제 지출 확정 아님");
        return new Projection(new LivingCashflowCalculator.Result(scenario,common.calculation().upper(),List.of(),
                common.calculation().observedBasis()),money,List.of(forecast),common.existingFunds(),
                common.obligations(),common.optionalSavings(),common.unknowns(),common.forecastPolicyRef(),
                common.selectedPrincipalOnly(),common.normalizedFlows());
    }

    private record History(List<Cycle> completed, Long spent, List<String> currentEvidence) {}

    private static History cycles(FinancialSnapshot snapshot, BankTransactionRow selected, LocalDate asOf, V5References refs,
                                      List<Decision> decisions, Map<Long, BankTransactionRow> bank,
                                      Map<Long, CardRow> cards, Map<Long, CardUsageRow> usage, List<String> reasons) {
        var salaries = snapshot.bankTransactions().stream()
                .filter(V5ReservationProjection::isSalary)
                .filter(t -> Objects.equals(t.accountId(), selected.accountId()))
                .sorted(Comparator.comparing(BankTransactionRow::transDate)).toList();
        if (salaries.isEmpty() || !Objects.equals(salaries.getLast().id(), selected.id()))
            throw new IllegalStateException("최신 급여 기준 필요");
        if (salaries.size() < 4) return new History(List.of(), null, List.of());
        var boundaries = salaries.subList(salaries.size() - 4, salaries.size());
        Set<Ref> seen = new HashSet<>();
        Map<Ref, Decision> index = new HashMap<>();
        for (Decision d : decisions) {
            if (!seen.add(d.ref())) throw new IllegalStateException("분류 거래 중복");
            index.put(d.ref(), d);
            if (d.ref().source() == Source.BANK) {
                var original = bank.get(d.ref().id());
                if (original == null || !Objects.equals(original.accountId(), d.scopeId())
                        || !Objects.equals(original.transDate(), d.day()))
                    throw new IllegalStateException("은행 분류 원천 불일치");
            } else {
                var original = usage.get(d.ref().id());
                if (original == null || !Objects.equals(original.cardId(), d.scopeId())
                        || !Objects.equals(original.reversalOfId() != null && original.canceledDate() != null
                                ? original.canceledDate() : original.approvalDate(), d.day()))
                    throw new IllegalStateException("카드 분류 원천 불일치");
            }
        }
        List<Cycle> result = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            LocalDate start = boundaries.get(i).transDate();
            LocalDate end = i == 3 ? asOf.plusDays(1) : boundaries.get(i + 1).transDate();
            boolean complete = true;
            for (var t : bank.values()) {
                if (inCycle(t.transDate(), start, end) && !index.containsKey(new Ref(Source.BANK, t.id())))
                    complete = false;
            }
            for (var u : usage.values()) {
                LocalDate day = u.reversalOfId() != null && u.canceledDate() != null ? u.canceledDate() : u.approvalDate();
                if (inCycle(day, start, end) && !index.containsKey(new Ref(Source.CARD, u.id()))) complete = false;
            }
            long sum = 0L;
            Set<String> evidence = new LinkedHashSet<>();
            var boundary = boundaries.get(i);
            String boundaryRef = refs.ref("transaction", boundary.id());
            evidence.addAll(refs.evidence(boundaryRef, "MOCK_BANK", refs.day(boundary.transDate()),
                    "confirmed", i == 3 ? "선택한 급여 입금" : "완료 급여 주기 경계"));
            for (Decision d : decisions) {
                if (!inCycle(d.day(), start, end)) continue;
                boolean variable = d.category() == TransactionCategory.VARIABLE_INCLUDED;
                if (d.ref().source() == Source.BANK) {
                    var t = bank.get(d.ref().id());
                    if (t.reversalOfId() != null) {
                        var original = bank.get(t.reversalOfId());
                        variable = original != null && "VARIABLE_INCLUDED".equals(original.category());
                    }
                } else {
                    var u = usage.get(d.ref().id());
                    var c = cards.get(u.cardId());
                    if (c == null) throw new IllegalStateException("카드 소유권 불일치");
                    // 신용카드 소비는 결제예정 청구서로 별도 반영한다.
                    if ("CREDIT".equals(c.cardType())) continue;
                    if (!"DEBIT".equals(c.cardType())) {
                        complete = false;
                        continue;
                    }
                    if (u.reversalOfId() != null) {
                        var original = usage.get(u.reversalOfId());
                        variable = original != null && "VARIABLE_INCLUDED".equals(original.category());
                    }
                }
                if (d.forecastConsumptionKrw() == null) {
                    // 모름/미확인은 0원 거래로 위장하지 않는다.
                    complete = false;
                    continue;
                }
                if (!variable) continue;
                sum = Math.addExact(sum, d.forecastConsumptionKrw());
                String ref = refs.ref(d.ref().source() == Source.BANK ? "transaction" : "card-usage", d.ref().id());
                evidence.addAll(refs.evidence(ref, d.ref().source() == Source.BANK ? "MOCK_BANK" : "MOCK_CARD",
                        refs.day(d.day()), "confirmed", "분류 확인 변동 생활비"));
            }
            if (sum < 0) complete = false; // 이전 주기 지출의 환불 등 추가 정책 필요.
            if (!complete) reasons.add("급여 주기의 거래 분류 또는 환불 확인 필요");
            result.add(new Cycle(start, end, complete ? sum : null, List.copyOf(evidence)));
        }
        var current = result.getLast();
        return new History(List.copyOf(result.subList(0, 3)), current.variableCashKrw(), current.evidenceIds());
    }

    private static boolean inCycle(LocalDate day, LocalDate start, LocalDate end) {
        return day != null && !day.isBefore(start) && day.isBefore(end);
    }

    private static Map<Long, Long> matchedPayments(FinancialSnapshot data, Map<Long, BankTransactionRow> bank,
                                                   Map<Long, PlannedCashflowRow> flows, LocalDate asOf,
                                                   List<String> reasons) {
        Map<Long, Long> amounts = new HashMap<>();
        Map<Long, Long> byTransaction = new HashMap<>();
        Set<Long> matchIds = new HashSet<>();
        Set<List<Long>> pairs = new HashSet<>();
        for (var m : data.transactionMatches()) {
            if (!"SCHEDULE_PAYMENT".equals(m.matchType()) || "REJECTED".equals(m.matchStatus())) continue;
            if (!"CONFIRMED".equals(m.matchStatus())) {
                var pending = flows.get(m.plannedCashflowId());
                if (pending == null || !"CANCELLED".equals(pending.status()))
                    reasons.add("예정 납부 매칭 확정 여부 확인 필요");
                continue;
            }
            if (!matchIds.add(m.id()) || m.plannedCashflowId() == null
                    || !pairs.add(List.of(m.bankTransactionId(), m.plannedCashflowId())))
                throw new IllegalStateException("확정 예정지출 매칭 중복");
            var t = bank.get(m.bankTransactionId());
            var f = flows.get(m.plannedCashflowId());
            if (t == null || f == null || !Objects.equals(t.accountId(), f.paymentAccountId())
                    || !"OUT".equals(t.direction()) || !"CONFIRMED".equals(t.dedupStatus())
                    || t.transDate() == null || t.transDate().isAfter(asOf) || t.amount() == null
                    || t.reversalOfId() != null || bank.values().stream()
                        .anyMatch(r -> Objects.equals(r.reversalOfId(), t.id()))) {
                reasons.add("예정 납부 거래의 소유권·취소·정정 확인 필요");
                continue;
            }
            if (m.matchedAmount() == null || m.matchedAmount() <= 0) {
                reasons.add("예정 납부 매칭 금액 미확인");
                continue;
            }
            long total = byTransaction.merge(t.id(), m.matchedAmount(), Math::addExact);
            if (total > t.amount()) throw new IllegalStateException("실제 출금보다 매칭 합계가 큼");
            amounts.merge(f.id(), m.matchedAmount(), Math::addExact);
        }
        return amounts;
    }

    static Long cardRemaining(CardBillRow b) {
        if ("UNKNOWN".equals(b.status())) return null;
        if ("ESTIMATED".equals(b.status())) {
            // 예상 청구액과 기존 미납액의 중복 여부가 불명확하면 확정하지 않는다.
            return Objects.equals(b.paidAmount(), 0L) && Objects.equals(b.unpaidAmount(), 0L)
                    ? b.estimatedAmount() : null;
        }
        Long confirmed = b.confirmedAmount(), paid = b.paidAmount(), unpaid = b.unpaidAmount();
        if (confirmed == null || paid == null || unpaid == null
                || confirmed < 0 || paid < 0 || unpaid < 0 || paid > confirmed) return null;
        long remaining = confirmed - paid;
        if (unpaid == 0L) return remaining;
        if (Boolean.TRUE.equals(b.unpaidInConfirmedAmount()))
            return remaining == unpaid ? remaining : null;
        if (Boolean.FALSE.equals(b.unpaidInConfirmedAmount())) return Math.addExact(remaining, unpaid);
        return null;
    }

    private static boolean terminalOverride(ExpenseScheduleRow expense, Map<Long, PlannedCashflowRow> planned) {
        if(expense.originCashflowId()==null) return false;
        var origin=planned.get(expense.originCashflowId());
        return origin!=null && origin.expenseScheduleId()==null && "OUT".equals(origin.direction())
                && Set.of("PAID","CANCELLED").contains(origin.status())
                && (Set.of("LOAN","CARD","SAVINGS").contains(origin.sourceKind())
                    || "AUTO_TRANSFER".equals(origin.sourceKind()) && origin.savingsContractId()!=null);
    }

    static Kind kind(PlannedCashflowRow f, VerifiedInputs verified, ExpenseScheduleRow expense) {
        if ("IN".equals(f.direction())) return Kind.CONFIRMED_INFLOW;
        if (!"OUT".equals(f.direction())) return null;
        return switch (f.sourceKind()) {
            case "EXPENSE" -> {
                if(expense==null || expense.purpose()==null) yield null;
                yield switch(expense.purpose()) {
                    case "LIVING" -> verified.variableFlowIds().contains(f.id())?Kind.VARIABLE_LIVING:Kind.FIXED_LIVING;
                    case "CARD" -> Kind.CARD;
                    // 직접 입력한 약정 미연결 지출은 고객의 예상 확보 의무다. 허위 대출/저축 계약을 만들지 않는다.
                    case "DEBT","SAVING_INVESTMENT","OTHER" -> Kind.OTHER_REQUIRED;
                    default -> null;
                };
            }
            case "LOAN" -> Kind.LOAN;
            case "SAVINGS" -> Kind.OPTIONAL_SAVING;
            case "AUTO_TRANSFER" -> f.savingsContractId() == null ? null : Kind.OPTIONAL_SAVING;
            default -> null;
        };
    }

    private static void addFlow(List<Flow> flows, List<Map<String, Object>> obligations, PlannedCashflowRow f,
                                ExpenseScheduleRow expense, Kind kind, LocalDate due, Long matched,
                                Map<String, Long> reservedByFlow, Map<String, List<String>> fundEvidence,
                                Set<String> conditionalFlows, V5References refs, List<String> reasons, LocalDate asOf) {
        String ref = refs.ref("flow", f.id());
        String certainty = "CONFIRMED".equals(f.certainty()) ? "confirmed" :
                "ESTIMATED".equals(f.certainty()) ? "estimated" : "unknown";
        if (conditionalFlows.contains(ref) && !"unknown".equals(certainty)) certainty = "conditional";
        Long paid = matched != null ? matched : "SCHEDULED".equals(f.status())
                && f.matchedTransactionId() == null && f.processedAt() == null ? 0L : null;
        if (kind == Kind.CONFIRMED_INFLOW) paid = 0L;
        long reserved = reservedByFlow.getOrDefault(ref, 0L);
        if (f.amount() == null || paid == null || paid > f.amount()
                || reserved > f.amount() - paid || "FAILED".equals(f.status())
                || "UNKNOWN".equals(f.status()) || due == null) {
            certainty = "unknown";
            paid = null;
            if (kind.mandatory()) reasons.add("예정 지급액·기납부·기존 재원 확인 필요");
        }
        if (kind == Kind.CONFIRMED_INFLOW && !"confirmed".equals(certainty)) {
            reasons.add("예정 유입 확정 근거 미확인");
            return;
        }
        boolean manualOther=expense!=null && !"LIVING".equals(expense.purpose());
        var evidence = new ArrayList<>(refs.evidence(ref, "unknown".equals(certainty) ? "UNKNOWN" :
                "USER_INPUT".equals(f.sourceType())?"CUSTOMER_CONFIRMED":"MOCK_BANK",
                refs.day(due), certainty, manualOther?"고객 입력 "+expense.purpose()+" 예상 지출":"예정 현금흐름"));
        evidence.addAll(fundEvidence.getOrDefault(ref, List.of()));
        var flow = new Flow(ref, f.paymentAccountId() == null ? null : refs.ref("bank", f.paymentAccountId()),
                effectiveDay(due, asOf), kind, f.amount(), paid, paid == null ? null : reserved, certainty, evidence);
        flows.add(flow);
        if (kind.mandatory() && kind != Kind.VARIABLE_LIVING) {
            String wireKind = kind == Kind.LOAN ? "LOAN" : kind == Kind.CARD ? "CARD" : kind == Kind.OTHER_REQUIRED ? "OTHER" : "LIVING";
            obligations.add(obligation(flow, wireKind, manualOther?refs.ref("expense",expense.id()):null, refs));
        }
    }

    // 먼 미래의 임의 지급 건을 근거로 현재 주기의 누락된 정기지출을 0원 처리하지 않는다.
    static boolean isKnownLaterExpense(ExpenseScheduleRow e, PlannedCashflowRow f, LocalDate asOf,
                                       LocalDate nextPayday, Map<Long, PlannedCashflowRow> planned) {
        if (!"RECURRING".equals(e.scheduleType()) || e.dayOfMonth()==null || e.dayOfMonth()<1 || e.dayOfMonth()>31
                || e.amount()==null || e.paymentAccountId()==null || e.paymentCardId()!=null
                || !Objects.equals(f.expenseScheduleId(),e.id()) || !"EXPENSE".equals(f.sourceKind())
                || !"OUT".equals(f.direction()) || !"SCHEDULED".equals(f.status())
                || f.matchedTransactionId()!=null || f.processedAt()!=null
                || !Set.of("CONFIRMED","ESTIMATED").contains(Objects.toString(f.certainty(),""))
                || f.expectedProcessingDate()==null || f.expectedProcessingDate().isBefore(nextPayday)
                || !Objects.equals(f.amount(),e.amount()) || !Objects.equals(f.paymentAccountId(),e.paymentAccountId()))
            return false;
        LocalDate start=e.startDate()!=null && e.startDate().isAfter(asOf)?e.startDate():asOf;
        YearMonth month=YearMonth.from(start);
        LocalDate nominal=month.atDay(Math.min(e.dayOfMonth(),month.lengthOfMonth()));
        if(nominal.isBefore(start)) {
            month=month.plusMonths(1);
            nominal=month.atDay(Math.min(e.dayOfMonth(),month.lengthOfMonth()));
        }
        return Objects.equals(nominal,f.scheduledDate())
            && (e.endDate()==null || !nominal.isAfter(e.endDate()))
            && (!nominal.isBefore(nextPayday) || "CONFIRMED".equals(f.certainty())
                || hasConfirmedOriginProcessingDate(e, f, planned));
    }

    /** 원천과 동일한 회차/계좌의 확정 처리일만 주기 경계 근거로 사용한다. 수정 금액은 확정하지 않는다. */
    private static boolean hasConfirmedOriginProcessingDate(ExpenseScheduleRow expense, PlannedCashflowRow flow,
                                                            Map<Long, PlannedCashflowRow> planned) {
        if (expense.originCashflowId() == null) return false;
        var origin = planned.get(expense.originCashflowId());
        return origin != null && origin.expenseScheduleId() == null
                && "OUT".equals(origin.direction()) && "SCHEDULED".equals(origin.status())
                && "CONFIRMED".equals(origin.certainty())
                && origin.matchedTransactionId() == null && origin.processedAt() == null
                && (Set.of("LOAN", "CARD", "SAVINGS").contains(Objects.toString(origin.sourceKind(), ""))
                    || "AUTO_TRANSFER".equals(origin.sourceKind()) && origin.savingsContractId() != null)
                && Objects.equals(origin.paymentAccountId(), flow.paymentAccountId())
                && Objects.equals(origin.scheduledDate(), flow.scheduledDate())
                && Objects.equals(origin.expectedProcessingDate(), flow.expectedProcessingDate());
    }

    private static LocalDate effectiveDay(LocalDate due, LocalDate asOf) {
        return due != null && due.isBefore(asOf) ? asOf : due;
    }

    private static String accountRef(V5References refs, Map<Long, BankAccountRow> bank, Long id) {
        if (id != null && !bank.containsKey(id)) throw new IllegalStateException("결제 계좌 소유권 불일치");
        return id == null ? null : refs.ref("bank", id);
    }

    private static Map<String, Object> obligation(Flow f, String kind, String target, V5References refs) {
        return row("obligation_ref", f.ref(), "kind", kind, "account_ref", f.accountRef(),
                "target_ref", target, "due_day", refs.day(f.day()), "required_krw", f.amountKrw(),
                "paid_krw", f.paidKrw(), "existing_funded_krw", f.existingKrw(),
                "new_required_krw", f.newRequiredKrw(), "certainty", f.certainty(), "evidence_ids", f.evidenceIds());
    }

    private static Map<String, Object> wireForecast(Scenario s, V5References refs, boolean customerPlan) {
        // 날짜 행에 시나리오 전체 근거를 반복하지 않는다. 동일 근거면 상위 시나리오에서 상속한다.
        // 개별 날짜에 고유 근거가 있는 경우에는 보존한다. 필수 필드와 내부 계산 근거는 유지한다.
        List<Map<String, Object>> daily = s.dailyBalances().stream()
                .map(d -> row("account_ref", d.accountRef(), "day", refs.day(d.day()), "balance_krw", d.balanceKrw(),
                        "certainty", s.certainty(), "evidence_ids",
                        d.evidenceIds().equals(s.evidenceIds()) ? List.of() : d.evidenceIds())).toList();
        return row("scenario_id", s.id(), "certainty", s.certainty(), "new_living_need_krw", s.newLivingNeedKrw(),
                "first_shortfall_day", refs.day(s.firstShortfall()), "max_shortfall_krw", s.maxShortfallKrw(),
                "daily_balances", daily, "evidence_ids", s.evidenceIds(), "description",
                "baseline".equals(s.id())
                        ? (customerPlan ? "고객 확인 이번 주기 소비계획 기준 신규 배정 전 자유재원 전망"
                                : "3개 주기 평균 기준 신규 배정 전 자유재원 전망")
                        : (customerPlan ? "관측 최대값과 고객 확인 소비계획을 고려한 신규 배정 전 자유재원 전망"
                                : "3개 주기 관측 최대값 기준 신규 배정 전 자유재원 전망"));
    }

    private static <T> Map<Long, T> index(List<T> rows, Function<T, Long> id) {
        Map<Long, T> result = new LinkedHashMap<>();
        for (T row : rows) {
            Long key = id.apply(row);
            if (key == null || result.putIfAbsent(key, row) != null)
                throw new IllegalStateException("현금흐름 원천 ID 중복 또는 누락");
        }
        return result;
    }
}
