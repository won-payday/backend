package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.service.DebtRepaymentCalculator.Lookup;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import static com.won.payday.ai.service.V5ReservationProjection.row;

/** #55의 서버 선계산, CALC 분기 및 공통 fact_pack 연결. 모델 호출/실행/세션 저장은 하지 않는다. */
@Component
@RequiredArgsConstructor
public class V5DebtAnalysis {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final V5DebtProjection debt;
    private final V5JsonSchemaValidator schema;

    public record Prepared(V5DebtProjection.Projection projection, Map<String,Object> context,
                           List<Map<String,Object>> calculations, List<Map<String,Object>> options,
                           List<Map<String,Object>> obligations, List<Map<String,Object>> unknowns) {
        @Override public String toString() { return "DebtPrepared[redacted]"; }
    }

    /** 같은 스냅샷의 정확한 견적만 선계산한다. 단일 금액의 허용 범위이며 중간 금액을 생성하지 않는다. */
    public Prepared prepare(V5RequestAssembler.Scope scope,FinancialSnapshot data,V5References refs,
                            Map<String,Object> context,V5CashflowProjection.Projection cashflow) {
        schema.validate("internal/context",context);
        LocalDate today=scope.asOf().atZoneSameInstant(SEOUL).toLocalDate();
        LocalDate next=today.plusDays(integer(context.get("next_payday")));
        if (!scope.runId().toString().equals(context.get("run_id"))
                || scope.dataVersion()!=integer(context.get("data_version")))
            throw new IllegalArgumentException("대출 계산 문맥 불일치");
        var projection=debt.project(scope,data,refs,next,cashflow);
        var calculations=new ArrayList<Map<String,Object>>();
        for (var obligation : projection.obligations())
            calculations.add(requiredCalculation(projection,context,"req-"+UUID.randomUUID(),(String)obligation.get("obligation_ref")));
        record Key(String loan,LocalDate date,long principal) {}
        Set<Key> seen=new HashSet<>();
        for (var q : projection.quotes()) {
            if (q.executionDate().isBefore(today) || !q.executionDate().isBefore(next)
                    || !seen.add(new Key(q.loanRef(),q.executionDate(),q.principal()))) continue;
            calculations.add(quote(scope,data,refs,projection,context,"req-"+UUID.randomUUID(),
                    q.loanRef(),q.executionDate(),q.principal()));
            if (q.executionDate().isAfter(today) && context.get("comparison_end_day")!=null
                    && integer(context.get("comparison_end_day"))>=refs.day(q.executionDate()))
                calculations.add(debt.waitingCostCalculation(scope,data,refs,projection,context,"req-"+UUID.randomUUID(),
                        q.loanRef(),q.executionDate(),q.principal(),today.plusDays(integer(context.get("comparison_end_day")))));
        }
        return new Prepared(projection,schema.readObject(schema.writeJson(context)),List.copyOf(calculations),
                debt.factPackOptions(scope,refs,calculations),mergeObligations(cashflow.obligations(),projection.obligations()),
                mergeUnknowns(cashflow.unknowns(),projection.unknowns()));
    }

    /** #21의 검증된 CALC 요청 ID를 사용한다. 입력에서 예산·가용액·금리·견적액을 받지 않는다. */
    public Map<String,Object> calculate(V5RequestAssembler.Scope scope,FinancialSnapshot data,V5References refs,
                                        Prepared prepared,String requestId,Map<String,Object> payload) {
        schema.validate("wire-calc",payload);
        if (!scope.equals(prepared.projection().scope())) throw new IllegalArgumentException("대출 계산 범위 불일치");
        refs.requireScope(scope.authenticatedUserId(),scope.runId(),scope.dataVersion(),scope.asOf());
        if (data.userId()!=scope.authenticatedUserId() || !data.dataAsOf().isEqual(scope.asOf()))
            throw new IllegalArgumentException("고객 소유 자료 불일치");
        V5RequestAssembler.verifyEvidence(payload,refs.evidenceIds());
        var input=V5RequestAssembler.object(payload.get("inputs"));
        String target=(String)input.get("target_ref");
        String op=(String)payload.get("operation");
        LocalDate today=scope.asOf().atZoneSameInstant(SEOUL).toLocalDate();
        var projection=prepared.projection();
        var context=prepared.context();
        return switch (op) {
            case "REQUIRED_PAYMENT" -> requiredCalculation(projection,context,requestId,target);
            case "DEBT_QUOTE","DEBT_EFFECT" -> {
                long day=integer(input.get("execution_day")), amount=integer(input.get("amount_krw"));
                LocalDate date=today.plusDays(day);
                if (!date.isBefore(projection.nextPayday())) throw new IllegalArgumentException("대출 실행일 범위 오류");
                if ("DEBT_QUOTE".equals(op)) yield quote(scope,data,refs,projection,context,requestId,target,date,amount);
                long end=integer(input.get("comparison_end_day"));
                if (end<day || context.get("comparison_end_day")==null || end!=integer(context.get("comparison_end_day")))
                    throw new IllegalArgumentException("대출 비교 종료일 오류");
                yield debt.waitingCostCalculation(scope,data,refs,projection,context,requestId,target,date,amount,today.plusDays(end));
            }
            default -> throw new IllegalArgumentException("대출 계산 서비스의 허용 연산이 아닙니다.");
        };
    }

    /** #21에서 공통 분석 전, 이미 검산된 생활비·저축투자 부분과 대출 결과를 결합한다. */
    public V5RequestAssembler.Sections combine(V5RequestAssembler.Scope scope,V5References refs,
            V5RequestAssembler.Sections base,Prepared prepared) {
        if (!scope.equals(prepared.projection().scope())) throw new IllegalArgumentException("분석 범위 불일치");
        refs.requireScope(scope.authenticatedUserId(),scope.runId(),scope.dataVersion(),scope.asOf());
        var projection=prepared.projection();
        var calculations=new ArrayList<Map<String,Object>>(base.calculationResults());
        calculations.addAll(prepared.calculations());
        V5RequestAssembler.verifyEvidence(calculations,refs.evidenceIds());
        Map<String,Object> fact=null;
        // 의무 조회 실패/미확인일 때 확정 FACT_PACK을 제공하지 않는다. 0원으로 위조하지 않는다.
        if (base.serverFactPack()!=null && projection.mandatoryNewKrw()!=null) {
            fact=schema.readObject(schema.writeJson(base.serverFactPack()));
            schema.validate("wire-fact-pack",fact);
            var obligations=maps(fact.get("obligations"));
            var expectedDebtRefs=new HashSet<String>();
            for (var o : prepared.obligations())
                if ("LOAN".equals(o.get("kind"))) expectedDebtRefs.add((String)o.get("obligation_ref"));
            var priorDebtRefs=new HashSet<String>();
            for (var o : obligations)
                if ("LOAN".equals(o.get("kind"))) priorDebtRefs.add((String)o.get("obligation_ref"));
            if (!priorDebtRefs.equals(expectedDebtRefs)) throw new IllegalStateException("기존 공통 의무와 대출 의무 불일치");
            fact.put("obligations",mergeObligations(obligations,projection.obligations()));
            var unknowns=mergeUnknowns(maps(fact.get("unknowns")),prepared.unknowns());
            fact.put("unknowns",unknowns);
            var options=new ArrayList<>(maps(fact.get("options")));
            if (options.stream().anyMatch(o -> "EXTRA_REPAYMENT".equals(o.get("purpose"))))
                throw new IllegalStateException("기존 대출 옵션 중복");
            long budget=integer(fact.get("discretionary_krw"));
            if (projection.lookup()==Lookup.AVAILABLE && projection.optionalBudgetCap()==null) {
                // #20 전체 필수액이 미확정 또는 예산 부족이면 대출 옵션을 추가하지 않는다.
                if (budget!=0L) throw new IllegalStateException("선택 예산 미확정");
            } else if (projection.optionalBudgetCap()!=null && budget>projection.optionalBudgetCap()) {
                throw new IllegalStateException("선택 예산 상한 초과");
            }
            for (var option : prepared.options())
                if (integer(option.get("new_allocation_krw"))<=budget) options.add(option);
            fact.put("options",options);
            // 근거 ID는 모두 서버가 등록한 가명 근거만 사용한다.
            fact.put("evidence_ids",refs.evidenceIds().stream().sorted().toList());
            schema.validate("wire-fact-pack",fact);
            V5RequestAssembler.verifyEvidence(fact,refs.evidenceIds());
        }
        return new V5RequestAssembler.Sections(base.completedSalaryCycles(),base.plannedFlows(),base.cardBills(),
                base.priorUnexecuted(),base.forecastPolicyRef(),projection.debt(),base.savingInvestment(),
                base.availableAllocationKrw(),fact,List.copyOf(calculations));
    }

    private Map<String,Object> quote(V5RequestAssembler.Scope scope,FinancialSnapshot data,V5References refs,
            V5DebtProjection.Projection projection,Map<String,Object> context,String requestId,
            String target,LocalDate date,long principal) {
        var loan=data.loans().stream().filter(l -> Objects.equals(refs.ref("loan",l.id()),target))
                .findFirst().orElseThrow(()->new IllegalArgumentException("고객 소유 대출 참조 없음"));
        Long cash=data.bankAccounts().stream().filter(a -> Objects.equals(a.id(),loan.repayAccountId()))
                .map(a -> refs.ref("bank",a.id())).findFirst().map(projection.accountBudgetCaps()::get).orElse(null);
        return debt.quoteCalculation(scope,data,refs,projection,context,requestId,target,date,principal,projection.optionalBudgetCap(),cash);
    }

    private Map<String,Object> requiredCalculation(V5DebtProjection.Projection projection,Map<String,Object> context,
                                                   String requestId,String target) {
        var rows=projection.obligations().stream().filter(o -> Objects.equals(target,o.get("obligation_ref"))
                || Objects.equals(target,o.get("target_ref"))).toList();
        if (rows.isEmpty()) throw new IllegalArgumentException("대출 의무 참조 없음");
        Long total=0L;
        boolean confirmed=true;
        Set<String> evidence=new LinkedHashSet<>();
        for (var o : rows) {
            Object raw=o.get("new_required_krw");
            total=DebtRepaymentCalculator.sum(total,raw==null?null:integer(raw));
            confirmed &= "confirmed".equals(o.get("certainty"));
            for (Object id : (List<?>)o.get("evidence_ids")) evidence.add((String)id);
        }
        // 특정 회차 금액이 알려져도 다른 대출 의무의 누락은 공통 자료에서 별도 보류된다.
        var blockers=total==null?List.of(row("code","REQUIRED_PAYMENT_UNKNOWN","message","납부액 또는 기존 재원 확인 필요",
                "evidence_refs",List.copyOf(evidence))):List.<Map<String,Object>>of();
        var result=row("request_id",requestId,"calculation_id","calc-"+UUID.randomUUID(),"context",context,
                "status",total==null?"UNKNOWN":confirmed?"VERIFIED":"CONDITIONAL","amount_krw",total,"effects",List.of(),
                "option",null,"forecast",null,"asset_score",null,"blockers",blockers,"evidence_refs",List.copyOf(evidence));
        schema.validate("internal/calculation-result",result);
        return result;
    }

    static List<Map<String,Object>> mergeObligations(List<Map<String,Object>> base,List<Map<String,Object>> debtRows) {
        Map<Object,Map<String,Object>> merged=new LinkedHashMap<>();
        for (var o : base) if (merged.putIfAbsent(o.get("obligation_ref"),o)!=null)
            throw new IllegalStateException("공통 의무 중복");
        for (var o : debtRows) {
            var old=merged.get(o.get("obligation_ref"));
            if (old!=null && !"LOAN".equals(old.get("kind"))) throw new IllegalStateException("대출 의무 원천 충돌");
            merged.put(o.get("obligation_ref"),o);
        }
        return List.copyOf(merged.values());
    }

    private static List<Map<String,Object>> mergeUnknowns(List<Map<String,Object>> a,List<Map<String,Object>> b) {
        var out=new LinkedHashSet<Map<String,Object>>(a);
        out.addAll(b);
        return List.copyOf(out);
    }

    private static List<Map<String,Object>> maps(Object value) {
        return ((List<?>)value).stream().map(V5RequestAssembler::object).toList();
    }
    private static long integer(Object value) {
        if (!(value instanceof Number n)) throw new IllegalArgumentException("정수 계산값 필요");
        return new BigDecimal(n.toString()).longValueExact();
    }
}
