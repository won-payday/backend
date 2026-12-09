package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.AllocationExecutionRow;
import com.won.payday.ai.dto.FinancialSnapshot.AllocationItemFundingRow;
import com.won.payday.ai.dto.FinancialSnapshot.AllocationItemRow;
import com.won.payday.ai.dto.FinancialSnapshot.AllocationPlanRow;
import com.won.payday.ai.dto.FinancialSnapshot.AutoTransferRow;
import com.won.payday.ai.dto.FinancialSnapshot.BankAccountRow;
import com.won.payday.ai.dto.FinancialSnapshot.BankTransactionRow;
import com.won.payday.ai.dto.FinancialSnapshot.CardBillLineRow;
import com.won.payday.ai.dto.FinancialSnapshot.CardBillRow;
import com.won.payday.ai.dto.FinancialSnapshot.CardRow;
import com.won.payday.ai.dto.FinancialSnapshot.CardUsageRow;
import com.won.payday.ai.dto.FinancialSnapshot.ExpenseScheduleRow;
import com.won.payday.ai.dto.FinancialSnapshot.FinancialProductRow;
import com.won.payday.ai.dto.FinancialSnapshot.FundReservationRow;
import com.won.payday.ai.dto.FinancialSnapshot.LoanRepaymentQuoteRow;
import com.won.payday.ai.dto.FinancialSnapshot.LoanRepaymentRow;
import com.won.payday.ai.dto.FinancialSnapshot.LoanRow;
import com.won.payday.ai.dto.FinancialSnapshot.LoanScheduleRow;
import com.won.payday.ai.dto.FinancialSnapshot.PlannedCashflowRow;
import com.won.payday.ai.dto.FinancialSnapshot.ProductScoreEvidenceRow;
import com.won.payday.ai.dto.FinancialSnapshot.ProductTermsRow;
import com.won.payday.ai.dto.FinancialSnapshot.SavingsBenefitProgressRow;
import com.won.payday.ai.dto.FinancialSnapshot.SavingsBenefitRow;
import com.won.payday.ai.dto.FinancialSnapshot.SavingsContractRow;
import com.won.payday.ai.dto.FinancialSnapshot.SavingsDepositRow;
import com.won.payday.ai.dto.FinancialSnapshot.SecuritiesAccountRow;
import com.won.payday.ai.dto.FinancialSnapshot.SecuritiesHoldingRow;
import com.won.payday.ai.dto.FinancialSnapshot.SecuritiesTransactionRow;
import com.won.payday.ai.dto.FinancialSnapshot.TransactionMatchRow;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static com.won.payday.ai.service.V5ReservationProjection.row;

/**
 * 인증 고객의 서버 스냅샷과 계산기의 검증된 섹션을 wire 요청으로 결합한다.
 * #4/#20/#55/#56이 계산/분류하지 않은 값을 여기서 임의로 채우지 않는다.
 * HTTP DTO, DB 원본 JSON, 이름/메모를 그대로 전달하지 않는다.
 */
@Component
@RequiredArgsConstructor
public class V5RequestAssembler {
    private final V5JsonSchemaValidator schema;
    private final V5WireGuard guard;
    private final V5InputProjection projection;
    private final V5ReservationProjection reservations;


    public record Scope(long authenticatedUserId, UUID runId, long dataVersion, OffsetDateTime asOf) {
        @Override public String toString() { return "Scope[redacted]"; }
    }

    /** 서비스 내부 전용. 모든 Map은 최신 소유 세션의 검증된 계산/분류 결과만 사용. */
    public record Sections(List<Map<String,Object>> completedSalaryCycles,
                           List<Map<String,Object>> plannedFlows,
                           List<Map<String,Object>> cardBills,
                           List<Map<String,Object>> priorUnexecuted,
                           String forecastPolicyRef,
                           Map<String,Object> debt,
                           Map<String,Object> savingInvestment,
                           Long availableAllocationKrw,
                           Map<String,Object> serverFactPack,
                           List<Map<String,Object>> calculationResults) {
        @Override public String toString() { return "Sections[redacted]"; }
    }

    public record Request(String key, String runId, long dataVersion, Map<String,Object> payload,
                          Set<String> evidenceIds, boolean planCorrection,
                          V5WireGuard.PlanRejected.Reason planCorrectionReason) {
        public Request(String key, String runId, long dataVersion, Map<String,Object> payload,
                       Set<String> evidenceIds) {
            this(key,runId,dataVersion,payload,evidenceIds,false,null);
        }
        public Request(String key, String runId, long dataVersion, Map<String,Object> payload,
                       Set<String> evidenceIds, boolean planCorrection) {
            this(key,runId,dataVersion,payload,evidenceIds,planCorrection,null);
        }
        public Request {
            if (planCorrection && !Set.of("pudding.prepare","wibee.prepare","dooji.prepare").contains(key))
                throw new IllegalArgumentException("PREPARE 역할의 서버 교정만 허용");
            if (!planCorrection && planCorrectionReason!=null)
                throw new IllegalArgumentException("PLAN 교정 사유 범위 오류");
        }
        Request forPlanCorrection() { return new Request(key,runId,dataVersion,payload,evidenceIds,true,planCorrectionReason); }
        Request forPlanCorrection(V5WireGuard.PlanRejected.Reason reason) {
            return new Request(key,runId,dataVersion,payload,evidenceIds,true,Objects.requireNonNull(reason));
        }
        @Override public String toString() { return "Request[redacted]"; }
    }

    /**
     * 모든 원천의 가명을 발급하는 공통 진입점.
     * 조회 서비스가 소유권을 검사한 결과만 사용. 새 원천은 기존 가명을 변경하지 않는다.
     */
    public void registerSources(Scope scope, FinancialSnapshot data, V5References refs) {
        require(scope.authenticatedUserId() == data.userId()
                && scope.asOf().isEqual(data.dataAsOf()), "고객 또는 스냅샷 불일치");
        refs.requireScope(scope.authenticatedUserId(), scope.runId(), scope.dataVersion(), scope.asOf());
        register(refs,"bank",data.bankAccounts(),BankAccountRow::id);
        register(refs,"transaction",data.bankTransactions(),BankTransactionRow::id);
        register(refs,"card",data.cards(),CardRow::id);
        register(refs,"card-usage",data.cardUsages(),CardUsageRow::id);
        register(refs,"bill",data.cardBills(),CardBillRow::id);
        register(refs,"bill-line",data.cardBillLines(),CardBillLineRow::id);
        register(refs,"flow",data.plannedCashflows(),PlannedCashflowRow::id);
        register(refs,"expense",data.expenseSchedules(),ExpenseScheduleRow::id);
        register(refs,"transfer",data.autoTransfers(),AutoTransferRow::id);
        register(refs,"match",data.transactionMatches(),TransactionMatchRow::id);
        register(refs,"reservation",data.fundReservations(),FundReservationRow::id);
        register(refs,"loan",data.loans(),LoanRow::id);
        register(refs,"loan-schedule",data.loanSchedules(),LoanScheduleRow::id);
        register(refs,"repayment",data.loanRepayments(),LoanRepaymentRow::id);
        register(refs,"quote",data.loanRepaymentQuotes(),LoanRepaymentQuoteRow::id);
        register(refs,"saving",data.savingsContracts(),SavingsContractRow::id);
        register(refs,"deposit",data.savingsDeposits(),SavingsDepositRow::id);
        register(refs,"benefit",data.savingsBenefits(),SavingsBenefitRow::id);
        register(refs,"benefit-progress",data.savingsBenefitProgress(),SavingsBenefitProgressRow::id);
        register(refs,"securities",data.securitiesAccounts(),SecuritiesAccountRow::id);
        register(refs,"holding",data.securitiesHoldings(),SecuritiesHoldingRow::id);
        register(refs,"securities-transaction",data.securitiesTransactions(),SecuritiesTransactionRow::id);
        register(refs,"plan",data.allocationPlans(),AllocationPlanRow::id);
        register(refs,"item",data.allocationItems(),AllocationItemRow::id);
        register(refs,"execution",data.allocationExecutions(),AllocationExecutionRow::id);
        register(refs,"funding",data.allocationItemFundings(),AllocationItemFundingRow::id);
        register(refs,"terms",data.productTerms(),ProductTermsRow::id);
        register(refs,"product",data.financialProducts(),FinancialProductRow::id);
        register(refs,"score",data.productScoreEvidence(),ProductScoreEvidenceRow::id);
    }

    public V5ReservationProjection.Result existingFunds(Scope scope, FinancialSnapshot data,
                        long depositId, V5References refs,
                        Optional<V5ReservationProjection.SyntheticScope> synthetic) {
        registerSources(scope,data,refs);
        return fundingForAnalysis(data,salary(data,depositId),refs,synthetic);
    }

    // 일반 분석은 선택 급여만 사용한다. 과거 독립 검산의 명시적으로 승인된 합성 경로만 기존 정책을 보존한다.
    private V5ReservationProjection.Result fundingForAnalysis(FinancialSnapshot data, BankTransactionRow salary,
            V5References refs, Optional<V5ReservationProjection.SyntheticScope> synthetic) {
        Objects.requireNonNull(synthetic);
        if (synthetic.isEmpty()) {
            // 원천의 예약·실제 잔액은 수정하지 않는다. 의무 차감 및 AI 재원 후보에만 포함하지 않는다.
            return new V5ReservationProjection.Result(List.of(), List.of(), List.of(), Map.of());
        }
        return reservations.project(data,salary,refs,synthetic);
    }

    /** 첫 호출 전 서버 사실과 현재 재원 정책이 정확히 같은지 확인. 미확정은 예외 경로 null. */
    public Request analyze(Scope scope, FinancialSnapshot data, long depositId, long budget,
                           Map<String,Object> context, V5References refs, Sections sections,
                           List<V5InputProjection.ScopedAnswer> answers,
                           Optional<V5ReservationProjection.SyntheticScope> synthetic) {
        registerSources(scope,data,refs);
        var salary = salary(data,depositId);
        if (budget <= 0 || budget > salary.amount()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "선택 원금은 0원보다 크고 실제 급여 이하여야 합니다.");
        }
        require(sections.availableAllocationKrw() == null
                || sections.availableAllocationKrw() >= 0 && sections.availableAllocationKrw() <= budget,
                "가용 원금 오류");
        schema.validate("internal/context",context);
        require(scope.runId().toString().equals(context.get("run_id"))
                && equal(scope.dataVersion(),context.get("data_version")),"분석 문맥 불일치");

        var setting = data.paydaySettings().stream().filter(s -> Objects.equals(s.salaryAccountId(),salary.accountId())).toList();
        require(setting.size() == 1,"급여 계좌 설정 확인 필요");
        var living = setting.getFirst().livingAccountId();
        var accounts = new ArrayList<Map<String,Object>>();
        for (var account : data.bankAccounts()) {
            String ref = refs.ref("bank",account.id());
            boolean known = "KRW".equals(account.currencyCode()) && "ACTIVE".equals(account.accountStatus())
                    && account.balanceAsOf() != null && !account.balanceAsOf().isAfter(scope.asOf())
                    && "SUCCESS".equals(data.lookupStatus("BANK").name());
            String kind = Objects.equals(account.id(),salary.accountId()) ? "SALARY"
                    : Objects.equals(account.id(),living) ? "LIVING" : "BANK";
            String certainty = known ? "confirmed" : "unknown";
            var ev = refs.evidence(ref,known ? "MOCK_BANK" : "UNKNOWN",refs.day(account.balanceAsOf()),
                    certainty,"입출금 계좌 조회");
            accounts.add(row("account_ref",ref,"kind",kind,"balance_krw",known ? account.balance() : null,
                    "withdrawable_krw",known ? account.withdrawableAmount() : null,
                    "as_of_day",refs.day(account.balanceAsOf()),"certainty",certainty,"evidence_refs",ev));
        }
        require(accounts.stream().anyMatch(a -> Objects.equals(a.get("account_ref"),refs.ref("bank",salary.accountId()))),
                "급여 계좌 소유권 확인 필요");
        var funds = fundingForAnalysis(data,salary,refs,synthetic);
        var fact = sections.serverFactPack();
        if (fact != null) {
            schema.validate("wire-fact-pack",fact);
            var facts = object(fact.get("facts"));
            require(equal(budget,facts.get("allocation_budget_krw"))
                    && equal(sections.availableAllocationKrw(),facts.get("available_allocation_krw")),
                    "공통 자료 원금 불일치");
            require(jsonEqual(funds.existingFunds(),fact.get("existing_funds")),
                    "기존 확보금이 공통 자료와 다릅니다.");
            // 미확인 확보금은 null 그대로 보존해야 하며 자동 차감으로 확정하지 않는다.
            require(!funds.unresolved(), "기존 확보금 미확인: 질문 또는 보류 필요");
            validateFunding(fact,funds.recognizedByRef());
        }
        var salaryRef = refs.ref("transaction",salary.id());
        refs.evidence(salaryRef,"MOCK_BANK",refs.day(salary.transDate()),"confirmed","선택한 급여 입금");
        var previous = data.bankTransactions().stream().filter(V5ReservationProjection::isSalary)
                .filter(t -> Objects.equals(t.accountId(),salary.accountId()) && t.transDate().isBefore(salary.transDate()))
                .map(BankTransactionRow::transDate).max(Comparator.naturalOrder()).orElse(null);
        var lookup = new LinkedHashMap<String,Object>();
        for (String type : List.of("BANK","CARD","LOAN","SAVINGS","SECURITIES"))
            lookup.put(type.toLowerCase(Locale.ROOT),("LOAN".equals(type)
                    ? V5DebtProjection.verifiedLoanLookupStatus(data) : data.lookupStatus(type)).name());
        var cashflow = row("accounts",accounts,"completed_salary_cycles",sections.completedSalaryCycles(),
                "planned_flows",sections.plannedFlows(),"card_bills",sections.cardBills(),
                "earmarks",funds.earmarks(),"prior_unexecuted",sections.priorUnexecuted(),
                "forecast_policy_ref",sections.forecastPolicyRef());
        // 기존 확보금과 이전 미실행 재원은 동일 참조를 두 번 포함할 수 없다.
        Set<Object> ids = new HashSet<>();
        for (var fund : funds.earmarks()) ids.add(fund.get("earmark_ref"));
        for (var prior : sections.priorUnexecuted())
            require(ids.add(prior.get("earmark_ref")),"기존/이전 재원 중복");
        var payload = row("context",context,"salary_transaction_ref",salaryRef,"salary_amount_krw",salary.amount(),
                "allocation_budget_krw",budget,"available_allocation_krw",sections.availableAllocationKrw(),
                "salary_day",refs.day(salary.transDate()),"previous_salary_day",refs.day(previous),
                "salary_account_ref",refs.ref("bank",salary.accountId()),"living_account_ref",refs.ref("bank",living),
                "lookup_status",lookup,"cashflow",cashflow,"debt",sections.debt(),
                "saving_investment",sections.savingInvestment(),
                "common_answers",projection.answersFor("common",scope.runId().toString(),scope.dataVersion(),answers).common(),
                "calculation_results",sections.calculationResults(),"evidence",refs.evidenceRows(),"server_fact_pack",fact);
        return checked("common.analyze",scope,payload,refs.evidenceIds());
    }

    /**
     * 공통 자료는 서버가 확정한 결과만 사용. 개인 조건 및 답변은 자기 역할 전용.
     * calculationResults는 호출자가 공통 + 해당 역할 결과로만 투영한다.
     */
    public Request prepare(Scope scope, String role, Map<String,Object> context, Map<String,Object> facts,
                           List<V5InputProjection.ScopedAnswer> answers,
                           List<Map<String,Object>> calculationResults, Map<String,Object> localContext,
                           Set<String> allowedEvidence) {
        var filtered = projection.answersFor(role,scope.runId().toString(),scope.dataVersion(),answers);
        return checked(role+".prepare",scope,row("context",context,
                "fact_pack",projection.prepareFactPack(facts,context),"common_answers",filtered.common(),
                "private_answers",filtered.privateAnswers(),"calculation_results",calculationResults,
                "local_context",localContext),allowedEvidence);
    }

    public Request compare(Scope scope, Map<String,Object> original, Map<String,Object> edited,
                           List<Map<String,Object>> calculationResults, Map<String,Object> validation,
                           List<Map<String,Object>> changes, Set<String> allowedEvidence) {
        return checked("common.compare",scope,row("selected_original",original,"edited",edited,
                "calculation_results",calculationResults,"validation",validation,"changes",changes),allowedEvidence);
    }

    public Request checked(String key, Scope scope, Map<String,Object> payload, Set<String> allowedEvidence) {
        require(scope.authenticatedUserId() > 0 && scope.runId() != null && scope.dataVersion() > 0
                && scope.asOf() != null,"세션 범위 오류");
        var copied = schema.readObject(schema.writeJson(payload));
        String[] parts = key.split("\\.");
        require(parts.length == 2,"등록 키 오류");
        guard.validateRequest(key,row("run_id",scope.runId().toString(),"data_version",scope.dataVersion(),
                "request_id","server-validation","role",parts[0],"stage",parts[1],"payload",copied),
                scope.runId().toString(),scope.dataVersion());
        verifyEvidence(copied,allowedEvidence);
        return new Request(key,scope.runId().toString(),scope.dataVersion(),copied,Set.copyOf(allowedEvidence));
    }

    // 옵션별 재원 연결은 서버가 검산한다. 후보 간 대안은 동시에 사용하지 않으므로
    // 모든 옵션을 합산하지 않는다. 실제 선택안 전체는 #21의 재검산에서 합산 검증한다.
    private static void validateFunding(Map<String,Object> fact,Map<String,Long> balances) {
        for (Object raw : (List<?>)fact.get("options")) {
            var option = object(raw);
            Map<String,Long> used = new HashMap<>();
            for (Object entry : (List<?>)option.get("existing_funding")) {
                var funding = object(entry);
                String ref = (String)funding.get("earmark_ref");
                long amount = ((Number)funding.get("amount_krw")).longValue();
                require(amount > 0 && balances.containsKey(ref),"미확인 기존 재원 사용");
                used.merge(ref,amount,Math::addExact);
                require(used.get(ref) <= balances.get(ref),"기존 재원 중복 또는 초과");
            }
        }
    }

    static void verifyEvidence(Object value,Set<String> allowed) {
        if (value instanceof Map<?,?> map) {
            for (String key : List.of("evidence_ids","evidence_refs","terms_evidence_refs","public_evidence_ids")) {
                if (map.get(key) instanceof List<?> ids) require(allowed.containsAll(ids),"세션 외부 근거");
            }
            if (map.containsKey("evidence_id")) require(allowed.contains(map.get("evidence_id")),"세션 외부 근거");
            map.values().forEach(v -> verifyEvidence(v,allowed));
        } else if (value instanceof List<?> list) list.forEach(v -> verifyEvidence(v,allowed));
    }

    private static BankTransactionRow salary(FinancialSnapshot data,long depositId) {
        var rows = data.bankTransactions().stream().filter(t -> Objects.equals(t.id(),depositId))
                .filter(V5ReservationProjection::isSalary).toList();
        require(rows.size() == 1,"고객 소유 급여 입금 확인 필요");
        return rows.getFirst();
    }
    private static <T> void register(V5References refs,String kind,List<T> rows,Function<T,Long> id) {
        Set<Long> seen = new HashSet<>();
        for (T row : rows) {
            Long key = id.apply(row);
            require(seen.add(key),"원천 ID 중복");
            refs.register(kind,key);
        }
    }
    private boolean jsonEqual(Object a,Object b) {
        // 정수 타입 차이만 제거한다. 목록 순서는 서버 투영 순서를 그대로 유지한다.
        return Objects.equals(schema.readObject(schema.writeJson(row("value",a))),
                schema.readObject(schema.writeJson(row("value",b))));
    }
    private static boolean equal(Object a,Object b) {
        if (a instanceof Number x && b instanceof Number y)
            return new java.math.BigDecimal(x.toString()).compareTo(new java.math.BigDecimal(y.toString())) == 0;
        return Objects.equals(a,b);
    }
    @SuppressWarnings("unchecked")
    static Map<String,Object> object(Object value) { return (Map<String,Object>)value; }
    static void require(boolean condition,String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
