package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.SavingsContractRow;
import com.won.payday.ai.dto.FinancialSnapshot.SavingsDepositRow;
import com.won.payday.ai.dto.FinancialSnapshot.ProductTermsRow;
import com.won.payday.ai.dto.FinancialSnapshot.FinanceSyncRow;
import com.won.payday.ai.dto.FinancialSnapshot.PlannedCashflowRow;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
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
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import static com.won.payday.ai.service.V5ReservationProjection.row;
import static com.won.payday.ai.service.SavingInvestmentCalculator.money;
import static com.won.payday.ai.service.SavingInvestmentCalculator.positive;
import static com.won.payday.ai.service.SavingInvestmentCalculator.rate;
import static com.won.payday.ai.service.SavingInvestmentCalculator.sum;

/** #56: 동일 고객 스냅샷의 저축·투자 입력, 검산, 조건부 후보와 공통 분석 결합. */
@Component
@RequiredArgsConstructor
public class V5SavingInvestmentAnalysis {
    private static final ZoneId SEOUL=ZoneId.of("Asia/Seoul");
    private final V5RequestAssembler assembler;
    private final V5JsonSchemaValidator schema;
    private final AssetCompositionCalculator scores;
    private final SavingInvestmentCalculator calculator=new SavingInvestmentCalculator();

    private record Contract(SavingsContractRow source,String ref,String accountRef,boolean mock,boolean termsKnown,
                            Integer basis,List<SavingInvestmentCalculator.Deposit> deposits,boolean historyKnown,
                            Long paidThisMonth,Long balance,boolean freeProduct,boolean wonProduct,List<String> evidence,
                            Map<String,Object> wire) {}
    public record Prepared(V5RequestAssembler.Scope scope, Map<String,Object> context,
                           Map<String,Object> savingInvestment, Map<String,Object> currentAssetScore,
                           List<Map<String,Object>> options,List<Map<String,Object>> calculationResults,
                           List<Map<String,Object>> unknowns, Long optionalBudget, long salaryId,
                           List<Map<String,Object>> optionalSavings,List<Map<String,Object>> existingFunds) {
        @Override public String toString(){return "SavingInvestmentPrepared[redacted]";}
    }

    /** 서버 조회 성공 근거의 최신 범위만 사용한다. */
    private static List<FinanceSyncRow> proofs(FinancialSnapshot data,String endpoint) {
        Map<String,FinanceSyncRow> latest=new HashMap<>();
        for(var s:data.financeSyncs()) {
            if(!endpoint.equals(s.endpointCode())||!"MOCK_MYDATA".equals(s.sourceSystem())
                    || !((endpoint.startsWith("BANK-")?"0010001":"MOCK:SECURITIES").equals(s.institutionCode()))) continue;
            if(s.id()==null||s.requestedAt()==null) throw new IllegalStateException("금융 조회 근거 누락");
            latest.merge(s.scope()+":"+s.scopeKey(),s,(a,b)->{
                int order=a.requestedAt().toInstant().compareTo(b.requestedAt().toInstant());
                return order>0||order==0&&a.id()>b.id()?a:b;
            });
        }
        return List.copyOf(latest.values());
    }
    private static boolean proofKnown(FinanceSyncRow s,OffsetDateTime asOf) {
        return "SUCCESS".equals(s.lookupStatus())&&Boolean.TRUE.equals(s.allPagesFetched())
                &&s.resultCount()!=null&&s.resultCount()>=0&&s.dataAsOf()!=null&&s.dataAsOf().isEqual(asOf)
                &&!s.requestedAt().isAfter(asOf);
    }
    private static boolean count(FinancialSnapshot data,String endpoint,long expected) {
        var proofs=proofs(data,endpoint);
        return !proofs.isEmpty()&&proofs.stream().allMatch(s->proofKnown(s,data.dataAsOf()))
                &&proofs.stream().mapToLong(s->s.resultCount()).sum()==expected;
    }
    private static boolean sync(FinancialSnapshot data,String endpoint,Long id) {
        return id!=null&&proofs(data,endpoint).stream().anyMatch(s->id.equals(s.id())&&proofKnown(s,data.dataAsOf()));
    }
    private static boolean bankComplete(FinancialSnapshot data) {
        return "SUCCESS".equals(data.lookupStatus("BANK").name())&&"SUCCESS".equals(data.lookupStatus("SAVINGS").name())
                &&count(data,"BANK-001",(long)data.bankAccounts().size()+data.savingsContracts().size()+data.loans().size())
                &&count(data,"BANK-002",data.savingsContracts().size())
                &&count(data,"BANK-003",(long)data.bankAccounts().size()+data.savingsContracts().size())
                &&data.bankAccounts().stream().allMatch(a->sync(data,"BANK-003",a.syncId()))
                &&data.savingsContracts().stream().allMatch(a->sync(data,"BANK-003",a.syncId()));
    }
    private static boolean secComplete(FinancialSnapshot data) {
        return "SUCCESS".equals(data.lookupStatus("SECURITIES").name())
                &&count(data,"SEC-001",data.securitiesAccounts().size())
                &&count(data,"SEC-002",data.securitiesAccounts().size())
                &&count(data,"SEC-004",data.securitiesHoldings().size())
                &&data.securitiesAccounts().stream().allMatch(a->sync(data,"SEC-002",a.syncId()))
                &&data.securitiesHoldings().stream().allMatch(h->sync(data,"SEC-004",h.syncId()));
    }
    private static boolean historyComplete(FinancialSnapshot data) {
        var proofs=proofs(data,"BANK-004");
        return !proofs.isEmpty()&&proofs.stream().allMatch(s->proofKnown(s,data.dataAsOf()))
                &&proofs.stream().allMatch(s->s.resultCount()==data.bankTransactions().stream().filter(t->Objects.equals(t.syncId(),s.id())).count()
                        +data.savingsDeposits().stream().filter(t->Objects.equals(t.syncId(),s.id())).count())
                &&data.savingsDeposits().stream().allMatch(d->sync(data,"BANK-004",d.syncId()));
    }

    /**
     * 최신 선택 급여 정책: 기존 자동납입의 재원 확보는 필수이며 이자 혜택의 선택 계산과 분리한다.
     * null은 원천 또는 회차 미확인이다. 조회 실패/누락을 0원으로 대체하지 않는다.
     */
    static List<Map<String,Object>> mandatorySavings(FinancialSnapshot data, V5References refs,
            V5CashflowProjection.Projection cashflow, LocalDate today, LocalDate next, long salaryAccountId) {
        if (!cashflow.selectedPrincipalOnly() || !cashflow.existingFunds().isEmpty()
                || !bankComplete(data) || !count(data,"BANK-014",data.autoTransfers().size())
                || !data.autoTransfers().stream().allMatch(t -> sync(data,"BANK-014",t.syncId()))) return null;
        var options = new ArrayList<Map<String,Object>>();
        Set<List<Object>> occurrences = new HashSet<>();
        Set<Long> checked = new HashSet<>();
        // 회차가 누락된 활성 적금 이체가 있으면 선택 예산을 확정하지 않는다.
        for (var transfer : data.autoTransfers()) {
            if (!"ACTIVE".equals(transfer.status())) continue;
            var targets = data.savingsContracts().stream()
                    .filter(c -> c.institutionCode()!=null && c.sourceAccountKey()!=null
                            && Objects.equals(c.institutionCode(),transfer.scheduledOrgCode())
                            && Objects.equals(c.sourceAccountKey(),transfer.destinationAccountKey())).toList();
            if (targets.isEmpty()) continue; // 다른 상품/증권 이체는 기존 별도 검증 경로.
            if (targets.size()!=1 || !Set.of("VERIFIED","MOCK").contains(Objects.toString(transfer.ruleStatus(),""))
                    || !"MONTHLY".equals(transfer.cycleCode()) || transfer.cycleDetailCode()==null
                    || !transfer.cycleDetailCode().matches("[0-9]{1,2}") || transfer.startDate()==null) return null;
            int nominalDay=Integer.parseInt(transfer.cycleDetailCode());
            if (nominalDay<1 || nominalDay>31) return null;
            var contract=targets.getFirst();
            for (YearMonth m=YearMonth.from(today); !m.isAfter(YearMonth.from(next)); m=m.plusMonths(1)) {
                LocalDate nominal=m.atDay(Math.min(nominalDay,m.lengthOfMonth()));
                if (nominal.isBefore(today) || !nominal.isBefore(next)
                        || nominal.isBefore(transfer.startDate()) || transfer.endDate()!=null && nominal.isAfter(transfer.endDate())) continue;
                var rows=data.plannedCashflows().stream().filter(f -> Objects.equals(f.autoTransferId(),transfer.id())
                        && Objects.equals(f.scheduledDate(),nominal) && !"CANCELLED".equals(f.status())).toList();
                if (rows.size()!=1 || !Objects.equals(rows.getFirst().savingsContractId(),contract.id())
                        || rows.getFirst().expectedProcessingDate()==null) return null;
            }
        }
        for (var obligation : cashflow.optionalSavings()) {
            String flowRef=(String)obligation.get("obligation_ref");
            var matches=data.plannedCashflows().stream().filter(f -> Objects.equals(flowRef,refs.ref("flow",f.id()))).toList();
            if (matches.size()!=1) return null;
            var flow=matches.getFirst();
            if (!checked.add(flow.id()) || !"AUTO_TRANSFER".equals(flow.sourceKind()) || !"OUT".equals(flow.direction())
                    || !"SCHEDULED".equals(flow.status()) || flow.autoTransferId()==null || flow.savingsContractId()==null
                    || flow.expenseScheduleId()!=null || flow.loanScheduleId()!=null || flow.cardBillId()!=null
                    || flow.scheduledDate()==null || flow.expectedProcessingDate()==null
                    || flow.expectedProcessingDate().isBefore(today) || !flow.expectedProcessingDate().isBefore(next)
                    || !Set.of("CONFIRMED","ESTIMATED").contains(Objects.toString(flow.certainty(),""))
                    || flow.processedAt()!=null || flow.matchedTransactionId()!=null
                    || !Objects.equals(flow.paymentAccountId(),salaryAccountId) || !positive(flow.amount())
                    || !occurrences.add(List.of(flow.autoTransferId(),flow.scheduledDate()))
                    || data.transactionMatches().stream().anyMatch(m -> Objects.equals(m.plannedCashflowId(),flow.id())
                            && !"REJECTED".equals(m.matchStatus()))
                    || !Objects.equals(number(obligation.get("required_krw")),flow.amount())
                    || !Objects.equals(number(obligation.get("paid_krw")),0L)
                    || !Objects.equals(number(obligation.get("existing_funded_krw")),0L)
                    || !Objects.equals(number(obligation.get("new_required_krw")),flow.amount())
                    || !Objects.equals(number(obligation.get("due_day")),Long.valueOf(refs.day(flow.expectedProcessingDate())))) return null;
            var contracts=data.savingsContracts().stream().filter(c -> Objects.equals(c.id(),flow.savingsContractId())).toList();
            var transfers=data.autoTransfers().stream().filter(t -> Objects.equals(t.id(),flow.autoTransferId())).toList();
            if (contracts.size()!=1 || transfers.size()!=1) return null;
            var contract=contracts.getFirst();
            var transfer=transfers.getFirst();
            if (!"ACTIVE".equals(contract.status()) || !"SAVINGS".equals(contract.productType())
                    || contract.institutionCode()==null || contract.sourceAccountKey()==null
                    || !Objects.equals(contract.institutionCode(),transfer.scheduledOrgCode())
                    || !Objects.equals(contract.sourceAccountKey(),transfer.destinationAccountKey())
                    || !Objects.equals(contract.paymentAccountId(),flow.paymentAccountId())
                    || contract.subscribedAt()==null || flow.scheduledDate().isBefore(contract.subscribedAt())
                    || contract.maturityDate()==null || !flow.expectedProcessingDate().isBefore(contract.maturityDate())
                    || !Objects.equals(transfer.sourceAccountId(),flow.paymentAccountId()) || !Objects.equals(transfer.amount(),flow.amount())
                    || !"ACTIVE".equals(transfer.status()) || !Set.of("VERIFIED","MOCK").contains(Objects.toString(transfer.ruleStatus(),""))
                    || !"MONTHLY".equals(transfer.cycleCode()) || transfer.startDate()==null
                    || flow.scheduledDate().isBefore(transfer.startDate())
                    || transfer.endDate()!=null && flow.scheduledDate().isAfter(transfer.endDate())
                    || transfer.cycleDetailCode()==null || !transfer.cycleDetailCode().matches("[0-9]{1,2}")) return null;
            int nominalDay=Integer.parseInt(transfer.cycleDetailCode());
            if (nominalDay<1 || nominalDay>31 || flow.scheduledDate().getDayOfMonth()!=Math.min(nominalDay,YearMonth.from(flow.scheduledDate()).lengthOfMonth())
                    || !Objects.equals(obligation.get("target_ref"),refs.ref("saving",contract.id()))
                    || !Objects.equals(obligation.get("account_ref"),refs.ref("bank",salaryAccountId))) return null;
            // 완료 납입은 예정 이체로 다시 배정하지 않는다. 연결이 불명확하면 보류한다.
            if (!historyComplete(data) || data.savingsDeposits().stream().anyMatch(d -> Objects.equals(d.contractId(),contract.id())
                    && "COMPLETED".equals(d.status()) && "DEPOSIT".equals(d.transactionType())
                    && "AUTO_TRANSFER".equals(d.transferMethod()) && d.reversalOfId()==null
                    && d.transactionDate()!=null && (d.transactionDate().equals(flow.scheduledDate())
                            || d.transactionDate().equals(flow.expectedProcessingDate())))) return null;
            var evidence=new LinkedHashSet<>(strings(obligation.get("evidence_ids")));
            evidence.addAll(refs.evidence(refs.ref("transfer",transfer.id()),"MOCK_BANK",
                    refs.day(flow.scheduledDate()),"conditional","모의 예정 자동이체"));
            if (evidence.isEmpty() || !refs.evidenceIds().containsAll(evidence)) return null;
            var option=AnalysisFinancialInputs.option("SAVING_DEPOSIT",refs.ref("bank",salaryAccountId),
                    flow.amount(),flow.amount(),List.copyOf(evidence));
            option.put("option_id",AnalysisCandidateVerifier.SCHEDULED_SAVING_PREFIX+flowRef);
            option.put("target_ref",refs.ref("saving",contract.id()));
            option.put("obligation_ref",flowRef);
            option.put("execution_day",refs.day(flow.expectedProcessingDate()));
            option.put("deadline_day",refs.day(flow.expectedProcessingDate()));
            option.put("execution_total_krw",flow.amount());
            option.put("certainty","estimated"); // 금액 확보와 실제 자동이체 처리 성공은 별개다.
            option.put("conditions",List.of("기존 기관 자동납입 예정액을 확보합니다. 별도 추가 납입을 실행하지 않습니다.",
                    "실제 처리일·잔액·약정 조건은 실행 전에 재확인합니다."));
            options.add(option);
        }
        // 이번 주기에 살아 있는 적금 예정 지급이 투영에서 사라져 필수액이 줄어드는 것을 막는다.
        for (var f : data.plannedCashflows()) {
            if (f.savingsContractId()==null || "CANCELLED".equals(f.status()) || "PAID".equals(f.status())
                    || !"OUT".equals(f.direction())) continue;
            if (f.expectedProcessingDate()==null || f.expectedProcessingDate().isBefore(next) && !checked.contains(f.id())) return null;
        }
        return List.copyOf(options);
    }

    public Prepared prepare(V5RequestAssembler.Scope scope,FinancialSnapshot data,V5References refs,
                            Map<String,Object> context,V5CashflowProjection.Projection cashflow,long salaryId) {
        return prepare(scope,data,refs,context,cashflow,salaryId,null);
    }

    public Prepared prepare(V5RequestAssembler.Scope scope,FinancialSnapshot data,V5References refs,
                            Map<String,Object> context,V5CashflowProjection.Projection cashflow,long salaryId,
                            Long finalOptionalBudget) {
        assembler.registerSources(scope,data,refs);
        validateContext(scope,refs,context);
        if(cashflow==null) throw new IllegalStateException("기존 현금흐름 검산 누락");
        var salary=data.bankTransactions().stream().filter(t->Objects.equals(t.id(),salaryId))
                .filter(V5ReservationProjection::isSalary).findFirst()
                .orElseThrow(()->new IllegalStateException("고객 소유 급여 원천 불일치"));
        LocalDate today=scope.asOf().atZoneSameInstant(SEOUL).toLocalDate();
        LocalDate next=today.plusDays(integer(context.get("next_payday")));
        boolean bank=bankComplete(data), sec=secComplete(data);
        List<Contract> contracts=contracts(data,refs,bank,today);
        List<Map<String,Object>> unknowns=new ArrayList<>();
        List<Map<String,Object>> holdingRows=new ArrayList<>(),accountRows=new ArrayList<>(),transactions=new ArrayList<>();
        var current=scores.snapshot(data,scope.asOf(),bank,sec);
        Set<String> assetEvidence=new LinkedHashSet<>();
        if(bank) {
            for(var a:data.bankAccounts()) {
                boolean known="KRW".equals(a.currencyCode())&&"ACTIVE".equals(a.accountStatus())
                        &&a.balanceAsOf()!=null&&!a.balanceAsOf().isAfter(scope.asOf())
                        &&"SUCCESS".equals(data.lookupStatus("BANK").name());
                assetEvidence.addAll(refs.evidence(refs.ref("bank",a.id()),known?"MOCK_BANK":"UNKNOWN",
                        refs.day(a.balanceAsOf()),known?"confirmed":"unknown","입출금 계좌 조회"));
            }
            for(var c:contracts) assetEvidence.addAll(c.evidence());
        }
        if(sec) {
            for(var a:data.securitiesAccounts()) {
                String ref=refs.ref("securities",a.id());
                boolean valid="KRW".equals(a.currencyCode())&&Boolean.FALSE.equals(a.isAccountLink())
                        &&a.valuationAt()!=null&&a.valuationAt().isEqual(scope.asOf())&&money(a.cashBalance());
                var ev=evidence(refs,ref,valid?"MOCK_SECURITIES":"UNKNOWN",refs.day(a.valuationAt()),valid?"confirmed":"unknown","증권 원화 예수금");
                assetEvidence.addAll(ev);
                accountRows.add(row("account_ref",ref,"kind","SECURITIES","balance_krw",valid?a.cashBalance():null,
                        "withdrawable_krw",valid&&money(a.withdrawableAmount())?a.withdrawableAmount():null,
                        "as_of_day",refs.day(a.valuationAt()),"certainty",valid?"confirmed":"unknown","evidence_refs",ev));
            }
            for(var h:data.securitiesHoldings()) {
                if(Boolean.FALSE.equals(h.isExecution())) continue;
                String ref=refs.ref("holding",h.id());
                var classification=current.holdings().get(h.id());
                var ev=new ArrayList<>(evidence(refs,ref,"MOCK_SECURITIES",refs.day(h.valuationAt()),"conditional","모의 현재 보유 상품"));
                String scoreRef=null;
                if(classification!=null&&classification.evidenceId()!=null) {
                    scoreRef=refs.ref("score",classification.evidenceId());
                    var er=data.productScoreEvidence().stream().filter(x->Objects.equals(x.id(),classification.evidenceId())).findFirst().orElseThrow();
                    boolean official=AssetCompositionCalculator.GRADE_OFFICIAL.equals(classification.gradeSource());
                    ev.addAll(evidence(refs,scoreRef,official?"OFFICIAL_TERMS":"SERVICE_ASSUMPTION",refs.day(er.sourceAsOf()),"confirmed",
                            official?"공식 상품 위험등급 및 내부 분류 기준":"페이데이 서비스 위험등급 규칙"));
                }
                assetEvidence.addAll(ev);
                var source=data.productScoreEvidence().stream().filter(x->Objects.equals(x.id(),h.scoreEvidenceId())&&Objects.equals(x.productId(),h.productId())).findFirst().orElse(null);
                holdingRows.add(row("holding_ref",ref,"product_ref",refs.ref("product",h.productId()),"account_ref",refs.ref("securities",h.accountId()),
                        "valuation_krw",Boolean.TRUE.equals(h.isExecution())&&classification!=null&&money(h.valuationAmount())?h.valuationAmount():null,
                        "valuation_day",refs.day(h.valuationAt()),"internal_score",classification==null?null:classification.score(),
                        "score_evidence_ref",scoreRef,"classification_reason",classification==null?"평가액 확인 필요":classification.reason(),
                        "past_return",h.historicalReturnRatio(),"evidence_refs",ev,
                        "risk_grade",classification==null?null:classification.grade(),"risk_grade_source_ref",scoreRef,
                        "classification_policy_version",scoreRef==null?null:AssetCompositionCalculator.POLICY,
                        "credit_rating",source==null?null:source.creditRating(),"rating_status",source==null?null:source.ratingStatus(),"is_execution",h.isExecution()));
            }
        }
        boolean txKnown=sec&&count(data,"SEC-003",data.securitiesTransactions().size());
        if(txKnown) for(var t:data.securitiesTransactions()) {
            if(!sync(data,"SEC-003",t.syncId())||t.transDate()==null||t.transDate().isAfter(today)) {txKnown=false;break;}
            String ref=refs.ref("securities-transaction",t.id());
            String kind=Set.of("DEPOSIT","WITHDRAWAL","BUY","SELL").contains(t.transType()==null?"":t.transType())?t.transType():"OTHER";
            String status=Set.of("COMPLETED","CANCELLED").contains(t.status()==null?"":t.status())?t.status():"UNKNOWN";
            transactions.add(row("transaction_ref",ref,"account_ref",refs.ref("securities",t.accountId()),
                    "product_ref",null,"kind",kind,"status",status,"day",refs.day(t.transDate()),
                    "amount_krw",money(t.amount())?t.amount():null,
                    "evidence_refs",evidence(refs,ref,"MOCK_SECURITIES",refs.day(t.transDate()),"conditional","모의 증권 관측 거래")));
        }
        if(!bank||!sec||current.result().classified()==null||current.result().unclassified()!=null&&current.result().unclassified()>0)
            unknowns.add(row("ref","asset-composition","reason","미조회 또는 사용 목적·상품 등급 미확인 자산은 점수에서 제외","evidence_ids",List.copyOf(assetEvidence)));
        for(var c:contracts) if(!c.termsKnown()||!c.historyKnown())
            unknowns.add(row("ref",c.ref(),"reason","적금 적용 약정 또는 납입 실적 미확인","evidence_ids",c.evidence()));
        var score=scoreMap(current.result(),List.copyOf(assetEvidence),"evidence_ids");
        var investment=row("contracts",contracts.stream().map(Contract::wire).toList(),"holdings",holdingRows,
                "securities_accounts",accountRows,"salary_already_in_assets",bank&&data.bankAccounts().stream().anyMatch(a->
                        Objects.equals(a.id(),salary.accountId())&&a.balanceAsOf()!=null&&a.balanceAsOf().isEqual(scope.asOf())
                        &&salary.transDate()!=null&&!salary.transDate().isAfter(today)&&sync(data,"BANK-004",salary.syncId()))?Boolean.TRUE:null,
                "securities_transactions",txKnown?transactions:null,"securities_orders",null);
        Long budget=number(cashflow.factFields().get("allocation_budget_krw"));
        Long mandatory=cashflow.calculation().baseline().mandatoryNeedKrw();
        Long optional=!cashflow.calculation().unresolved()&&money(budget)&&budget<=salary.amount()
                &&money(mandatory)&&mandatory<=budget?budget-mandatory:null;
        optional = boundedOptionalBudget(optional,finalOptionalBudget,cashflow.selectedPrincipalOnly());
        // 현재 설정의 급여 출금계좌와 실제 선택 급여가 일치하는 경우에만 후보 예산을 인정한다.
        if(data.paydaySettings().size()!=1||!Objects.equals(data.paydaySettings().getFirst().salaryAccountId(),salary.accountId())) optional=null;
        List<Map<String,Object>> calculations=new ArrayList<>(),options=new ArrayList<>();
        for(var c:contracts) {
            Long available=Objects.equals(c.source().paymentAccountId(),salary.accountId())
                    ? optionalBudget(data,salary.accountId(),optional,scope.asOf(),today,next,refs,cashflow):null;
            // 최신 경로의 예정 납입은 별도 필수 KEEP 옵션이다. 선택 납입으로 다시 만들지 않는다.
            for(var flow:cashflow.selectedPrincipalOnly()?List.<Map<String,Object>>of():cashflow.optionalSavings()) {
                if(!Objects.equals(c.ref(),flow.get("target_ref")))continue;
                var keep=keepOption(data,refs,context,c,flow,cashflow.existingFunds(),today,next,available);
                if(keep!=null) addOption(keep,calculations,options);
            }
            // 추가 자유 납입은 이번 달 실제 완료액·예정 납입을 함께 대조한 경우만 허용.
            Long cap=capacity(data,c,today,today);
            if(positive(cap)&&positive(available)&&c.wonProduct()&&c.source().paymentAccountId()!=null) {
                long amount=Math.min(cap,available);
                String id="calc-"+UUID.randomUUID();
                var op=option(c,"opt-"+c.ref()+"-extra",null,amount,amount,List.of(),0,
                        List.of("자유적립식 추가 납입. 최소 납입액·잔액·실행 직전 약정 재확인 필요"),List.of(),id,c.evidence());
                var result=result(context,"req-"+UUID.randomUUID(),id,"CONDITIONAL",cap,List.of(),op,null,List.of(),c.evidence());
                addOption(result,calculations,options);
            }
        }
        // 증권 이체 후보는 실제 보유 증권계좌에 입금하는 방향만 허용한다.
        // 주문/매수 및 이체 이후 위험상품 수익은 여기서 계산·승인하지 않는다.
        if(sec&&bank&&positive(optional)&&Boolean.TRUE.equals(investment.get("salary_already_in_assets"))) {
            var bankAccount=data.bankAccounts().stream().filter(a->Objects.equals(a.id(),salary.accountId())).findFirst().orElse(null);
            if(bankAccount!=null&&money(bankAccount.balance())&&money(bankAccount.withdrawableAmount())
                    &&Boolean.FALSE.equals(bankAccount.isMinus())&&"ACTIVE".equals(bankAccount.accountStatus())) {
                Long accountCap=optionalBudget(data,salary.accountId(),optional,scope.asOf(),today,next,refs,cashflow);
                long amount=accountCap==null?0L:accountCap;
                for(var a:data.securitiesAccounts()) {
                    if(amount<=0||!"KRW".equals(a.currencyCode())||!Boolean.FALSE.equals(a.isAccountLink())
                            || !money(a.cashBalance())||a.valuationAt()==null||!a.valuationAt().isEqual(scope.asOf()))continue;
                    String target=refs.ref("securities",a.id()),account=refs.ref("bank",bankAccount.id()),id="calc-"+UUID.randomUUID();
                    List<String> ev=new ArrayList<>(evidence(refs,target,"MOCK_SECURITIES",refs.day(a.valuationAt()),"confirmed","증권 원화 예수금"));
                    ev.addAll(refs.evidence(account,"MOCK_BANK",refs.day(bankAccount.balanceAsOf()),"confirmed","입출금 계좌 조회"));
                    var op=row("option_id","opt-"+target,"alternative_group","securities-transfer","scenario_id",null,
                            "purpose","SECURITIES_DEPOSIT","target_ref",target,"account_ref",account,"obligation_ref",null,
                            "new_allocation_krw",amount,"existing_funding",List.of(),"execution_total_krw",amount,
                            "execution_day",0,"available_from_day",0,"deadline_day",null,"quote_ref",null,
                            "conditions",List.of("증권계좌 입금만 수행. 매수 및 수익 보장 아님. 실제 실행 전 잔액 재확인"),
                            "effects",List.of(),"calculation_refs",List.of(id),"evidence_refs",ev,"certainty","conditional",
                            "validation_status","CONDITIONAL","amount_range",row("min_krw",1,"max_krw",amount,"step_krw",1));
                    addOption(result(context,"req-"+UUID.randomUUID(),id,"CONDITIONAL",amount,List.of(),op,null,List.of(),ev),calculations,options);
                }
            }
        }
        V5RequestAssembler.verifyEvidence(investment,refs.evidenceIds());
        V5RequestAssembler.verifyEvidence(calculations,refs.evidenceIds());
        return new Prepared(scope,schema.readObject(schema.writeJson(context)),investment,score,List.copyOf(options),
                List.copyOf(calculations),List.copyOf(unknowns),optional,salaryId,List.copyOf(cashflow.optionalSavings()),List.copyOf(cashflow.existingFunds()));
    }

    private List<Contract> contracts(FinancialSnapshot data,V5References refs,boolean bank,LocalDate today) {
        if(!bank)return List.of();
        boolean history=historyComplete(data);
        List<Contract> result=new ArrayList<>();
        for(var c:data.savingsContracts()) {
            String ref=refs.ref("saving",c.id()),accountRef=refs.ref("bank",c.paymentAccountId());
            var ev=new ArrayList<>(evidence(refs,ref,"MOCK_BANK",refs.day(c.balanceAsOf()),"conditional","고객 모의 적금 계약"));
            var terms=data.productTerms().stream().filter(t->Objects.equals(t.id(),c.appliedTermsId())
                    &&Objects.equals(t.productId(),c.productId())&&c.productId()!=null).findFirst().orElse(null);
            Map<String,Object> rules=rules(terms);
            boolean linked=terms!=null&&c.subscribedAt()!=null&&terms.effectiveFrom()!=null&&!c.subscribedAt().isBefore(terms.effectiveFrom())
                    &&(terms.effectiveTo()==null||!c.subscribedAt().isAfter(terms.effectiveTo()))&&"ACTIVE".equals(c.status());
            boolean mock=linked&&"MOCK_CONTRACT".equals(rules.get("source"))&&terms.termsVersion()!=null&&terms.termsVersion().startsWith("MOCK-CONTRACT-")
                    &&rate(c.appliedBaseRate())&&rules.get("base_rate") instanceof Number r&&c.appliedBaseRate().compareTo(new BigDecimal(r.toString()))==0
                    &&Objects.equals(number(rules.get("monthly_limit")),c.monthlyDepositLimit());
            boolean free="FREE".equals(rules.get("publicProductKey")),won="WON".equals(rules.get("publicProductKey"));
            var interest=object(object(rules.get("interest")).get("free_installment"));
            Integer basis=null;
            if(mock&&(free||won)) basis=365; // S13/S05 모의 계약 비교 기준, 실제 약정 확인 아님
            else if(linked&&"VERIFIED".equals(terms.verificationStatus())&&"SIMPLE_PER_DEPOSIT".equals(interest.get("method"))
                    &&Boolean.TRUE.equals(interest.get("start_inclusive"))&&Boolean.FALSE.equals(interest.get("maturity_date_inclusive"))
                    &&"FLOOR_KRW_AFTER_SUM".equals(interest.get("rounding"))&&number(interest.get("day_count_denominator"))!=null
                    &&Set.of(360L,365L,366L).contains(number(interest.get("day_count_denominator"))))
                basis=number(interest.get("day_count_denominator")).intValue();
            boolean known=linked&&basis!=null&&rate(c.appliedBaseRate())&&"FLEXIBLE".equals(c.accumulationType())
                    &&"SAVINGS".equals(c.productType())&&c.maturityDate()!=null&&c.maturityDate().isAfter(today);
            var termEv=known?evidence(refs,refs.ref("terms",terms.id()),mock?"SERVICE_ASSUMPTION":"OFFICIAL_TERMS",refs.day(terms.effectiveFrom()),mock?"conditional":"confirmed","적용 약정의 납입 및 이자 기준"):List.<String>of();
            ev.addAll(termEv);
            Long balance=c.balanceAsOf()!=null&&c.balanceAsOf().isEqual(data.dataAsOf())&&money(c.balance())?c.balance():null;
            boolean validHistory=history&&balance!=null;
            List<SavingInvestmentCalculator.Deposit> deposits=new ArrayList<>();List<Map<String,Object>> depositRows=new ArrayList<>();
            Long paid=0L,total=0L;
            Set<Long> bankIds=new HashSet<>();
            for(var d:data.savingsDeposits()) {
                if(!Objects.equals(d.contractId(),c.id()))continue;
                if("CANCELLED".equals(d.status()))continue;
                // 출금·정정·취소 연결이 미확인일 때 현재 납입 합계를 추정하지 않는다.
                if(!"COMPLETED".equals(d.status())||!"DEPOSIT".equals(d.transactionType())||d.reversalOfId()!=null
                        || d.transactionDate()==null||d.transactionDate().isAfter(today)||!positive(d.amount())
                        || !sync(data,"BANK-004",d.syncId())||d.bankTransactionId()!=null&&!bankIds.add(d.bankTransactionId())) {
                    validHistory=false;continue;
                }
                String dref=refs.ref("deposit",d.id());
                var de=evidence(refs,dref,"MOCK_BANK",refs.day(d.transactionDate()),"confirmed","완료 적금 납입 거래");
                ev.addAll(de); deposits.add(new SavingInvestmentCalculator.Deposit(dref,d.transactionDate(),d.amount(),true));
                depositRows.add(row("transaction_ref",dref,"day",refs.day(d.transactionDate()),"amount_krw",d.amount(),"evidence_refs",de));
                total=sum(total,d.amount());
                if(YearMonth.from(d.transactionDate()).equals(YearMonth.from(today)))paid=sum(paid,d.amount());
            }
            validHistory=validHistory&&Objects.equals(total,balance)&&paid!=null;
            // 월 합계 0원도 전체 납입 실적·잔액을 대조했을 때만 사용.
            List<Map<String,Object>> benefits=new ArrayList<>();
            if(known) for(var b:data.savingsBenefits()) {
                if(!Objects.equals(b.termsId(),c.appliedTermsId()))continue;
                String br=refs.ref("benefit",b.id());
                var be=new ArrayList<>(evidence(refs,br,mock?"SERVICE_ASSUMPTION":"OFFICIAL_TERMS",refs.day(terms.effectiveFrom()),"conditional","고객 적용 우대 조건"));
                var progress=data.savingsBenefitProgress().stream().filter(p->Objects.equals(p.benefitId(),b.id())
                        &&Objects.equals(p.contractId(),c.id())&&Objects.equals(p.termsId(),c.appliedTermsId())
                        &&p.evaluatedAt()!=null&&!p.evaluatedAt().isAfter(data.dataAsOf())).toList();
                var pr=progress.size()==1?progress.getFirst():null;
                boolean recognized=pr!=null&&Set.of("MET","NOT_MET","CONDITIONAL").contains(pr.status()==null?"":pr.status())
                        &&Set.of("MOCK","CUSTOMER_CONFIRMED").contains(pr.sourceType()==null?"":pr.sourceType());
                if(pr!=null)be.addAll(evidence(refs,refs.ref("benefit-progress",pr.id()),mock?"SERVICE_ASSUMPTION":"MOCK_BANK",
                        refs.day(pr.evaluatedAt()),recognized?"conditional":"unknown","기준일 우대 인정 실적"));
                ev.addAll(be);
                benefits.add(row("benefit_ref",br,"criteria_summary","AUTO_TRANSFER_11".equals(b.conditionCode())?"완료 인정 자동이체 횟수 조건":"적용 약정 우대 조건 확인 필요",
                        "required_amount_krw",b.thresholdAmount(),"recognized_amount_krw",recognized?pr.recognizedAmount():null,
                        "required_count",b.thresholdCount(),"recognized_count",recognized?pr.recognizedCount():null,
                        "recognition_end_day",pr==null?null:refs.day(pr.recognitionEndDate()),"bonus_rate",rate(b.bonusRate())?b.bonusRate():null,
                        "conditions",List.of("예정 거래는 인정 완료가 아님","만기 유지·실제 인정 마감 및 약정 재확인"),"evidence_refs",be));
            }
            Map<String,Object> wire=row("contract_ref",ref,"product_ref",refs.ref("product",c.productId()),
                    "terms_ref",known?refs.ref("terms",c.appliedTermsId()):null,"payment_account_ref",accountRef,
                    "start_day",refs.day(c.subscribedAt()),"maturity_day",refs.day(c.maturityDate()),"saving_type",c.accumulationType(),
                    "balance_krw",balance,"contract_rate",known?c.appliedBaseRate():null,"monthly_limit_krw",known?c.monthlyDepositLimit():null,
                    "completed_this_month_krw",validHistory?paid:null,"required_installment_krw",c.requiredMonthlyAmount(),
                    "maintained_plan_krw",c.plannedMonthlyAmount(),"min_deposit_krw",null,"additional_deposit_allowed",known?c.additionalDepositAllowed():null,
                    "terms_evidence_refs",termEv,"deposit_history",depositRows,"benefits",benefits,
                    "interest_calculation",known?row("day_count_basis",basis,"rounding_rule","FLOOR_KRW_AFTER_SUM",
                            "tax_rate",rate(c.taxRate())?c.taxRate():null,"tax_type",c.taxType(),"evidence_refs",termEv):null,"early_termination",null);
            result.add(new Contract(c,ref,accountRef,mock,known,basis,List.copyOf(deposits),validHistory,validHistory?paid:null,balance,free,won,
                    ev.stream().distinct().toList(),wire));
        }
        return List.copyOf(result);
    }

    private Long capacity(FinancialSnapshot data,Contract c,LocalDate date,LocalDate today) {
        var s=c.source();
        if(!c.termsKnown()||!c.historyKnown()||date==null||date.isBefore(today)||!date.isBefore(s.maturityDate()))return null;
        // 미래 월은 아직 실제 납입 실적이 없으므로 확정 용량으로 취급하지 않는다.
        if(!YearMonth.from(today).equals(YearMonth.from(date)))return null;
        Long completed=c.paidThisMonth();
        for(var f:data.plannedCashflows()) if(Objects.equals(f.savingsContractId(),s.id())&&!"CANCELLED".equals(f.status())&&!"PAID".equals(f.status())) {
            if(f.expectedProcessingDate()==null)return null;
            if(YearMonth.from(f.expectedProcessingDate()).equals(YearMonth.from(date))) completed=sum(completed,f.amount());
        }
        // FREE 계약 후반부 누적 제한의 정확한 경계·적용 방식이 미확인.
        if(c.freeProduct()&&!date.isBefore(s.subscribedAt().plusDays(java.time.temporal.ChronoUnit.DAYS.between(s.subscribedAt(),s.maturityDate())*2/3)))return null;
        return calculator.additionalCapacity(s.accumulationType(),s.monthlyDepositLimit(),completed,s.additionalDepositAllowed());
    }

    private Map<String,Object> keepOption(FinancialSnapshot data,V5References refs,Map<String,Object> context,Contract c,
            Map<String,Object> planned,List<Map<String,Object>> funds,LocalDate today,LocalDate next,Long available) {
        var s=c.source();String flowRef=(String)planned.get("obligation_ref");
        var flow=data.plannedCashflows().stream().filter(f->Objects.equals(refs.ref("flow",f.id()),flowRef)
                &&Objects.equals(f.savingsContractId(),s.id())).findFirst().orElse(null);
        if(flow==null||!c.termsKnown()||!c.historyKnown()||!positive(available)||!c.freeProduct()
                ||!Objects.equals(flow.paymentAccountId(),s.paymentAccountId())||!"SCHEDULED".equals(flow.status())
                ||!"OUT".equals(flow.direction())||flow.expectedProcessingDate()==null
                ||flow.expectedProcessingDate().isBefore(today)||!flow.expectedProcessingDate().isBefore(next)
                ||!flow.expectedProcessingDate().isBefore(s.maturityDate())||flow.changeDeadline()!=null&&flow.changeDeadline().isBefore(data.dataAsOf())
                ||!Objects.equals(planned.get("account_ref"),c.accountRef())||!Objects.equals(number(planned.get("required_krw")),flow.amount())
                ||!positive(flow.amount())||!Objects.equals(flow.amount(),s.plannedMonthlyAmount())||!money(s.monthlyDepositLimit())
                ||!"AUTO_TRANSFER".equals(flow.sourceKind())||flow.autoTransferId()==null||flow.matchedTransactionId()!=null||flow.processedAt()!=null)return null;
        var transfer=data.autoTransfers().stream().filter(t->Objects.equals(t.id(),flow.autoTransferId())&&Objects.equals(t.sourceAccountId(),s.paymentAccountId())
                &&Objects.equals(t.amount(),flow.amount())&&"ACTIVE".equals(t.status())&&sync(data,"BANK-014",t.syncId())).findFirst().orElse(null);
        if(transfer==null||!Set.of("VERIFIED","MOCK").contains(transfer.ruleStatus()==null?"":transfer.ruleStatus())
                ||!"MONTHLY".equals(transfer.cycleCode())||flow.scheduledDate()==null||transfer.startDate()==null
                ||!Objects.equals(transfer.cycleDetailCode(),String.format(java.util.Locale.ROOT,"%02d",flow.scheduledDate().getDayOfMonth()))
                ||flow.scheduledDate().isBefore(transfer.startDate())
                ||transfer.endDate()!=null&&flow.scheduledDate().isAfter(transfer.endDate()))return null;
        Long paid=number(planned.get("paid_krw")),existing=number(planned.get("existing_funded_krw"));
        if(!Objects.equals(paid,0L)||!money(existing)||!Set.of("confirmed","conditional","estimated").contains(planned.get("certainty")))return null;
        List<Map<String,Object>> funding=new ArrayList<>();
        List<String> ev=new ArrayList<>(c.evidence());
        ev.addAll(strings(planned.get("evidence_ids")));
        ev.addAll(evidence(refs,refs.ref("transfer",transfer.id()),"MOCK_BANK",refs.day(flow.scheduledDate()),"conditional","모의 예정 자동이체"));
        Set<String> seen=new HashSet<>();Long total=0L;
        for(var f:funds) {
            if(!flowRef.equals(f.get("obligation_ref")))continue;
            String fundRef=(String)f.get("earmark_ref");Long amount=number(f.get("remaining_krw"));
            if(fundRef==null||!seen.add(fundRef)||!"SAVING".equals(f.get("purpose"))||!Objects.equals(c.accountRef(),f.get("account_ref"))
                    ||!positive(amount)||!Set.of("confirmed","conditional").contains(f.get("certainty")))return null;
            var source=data.fundReservations().stream().filter(r->fundRef.equals(refs.ref("reservation",r.id()))
                    &&Objects.equals(r.plannedCashflowId(),flow.id())&&Objects.equals(r.accountId(),flow.paymentAccountId())
                    &&"ACTIVE".equals(r.status())&&"SAVING".equals(r.purpose())
                    &&Objects.equals(r.remainingAmount(),amount)).findFirst().orElse(null);
            if(source==null||strings(f.get("evidence_ids")).isEmpty()
                    ||!refs.evidenceIds().containsAll(strings(f.get("evidence_ids"))))return null;
            total=sum(total,amount);funding.add(row("earmark_ref",fundRef,"amount_krw",amount));ev.addAll(strings(f.get("evidence_ids")));
        }
        for(var r:data.fundReservations()) if(Objects.equals(r.plannedCashflowId(),flow.id())
                &&!Set.of("USED","RELEASED").contains(r.status()==null?"":r.status())&&!seen.contains(refs.ref("reservation",r.id())))return null;
        if(!Objects.equals(total,existing))return null;
        Long needed=calculator.newAllocation(flow.amount(),paid,existing);
        if(!positive(needed)||needed>available||!Objects.equals(needed,number(planned.get("new_required_krw"))))return null;
        LocalDate date=flow.expectedProcessingDate();
        Long completed=YearMonth.from(today).equals(YearMonth.from(date))?c.paidThisMonth():0L;
        for(var other:data.plannedCashflows()) if(!Objects.equals(flow.id(),other.id())&&Objects.equals(other.savingsContractId(),s.id())
                &&!"CANCELLED".equals(other.status())&&!"PAID".equals(other.status())) {
            if(other.expectedProcessingDate()==null)return null;
            if(YearMonth.from(date).equals(YearMonth.from(other.expectedProcessingDate())))completed=sum(completed,other.amount());
        }
        Long month=sum(completed,flow.amount());
        if(month==null||month>s.monthlyDepositLimit()||!money(c.balance())||month>c.balance()/2)return null;
        // 1회 유지 조건은 합성 약정으로만 제시한다. 정확한 후반부 한도·인정 마감은 실행 전 확인 필요.
        List<Map<String,Object>> effects=new ArrayList<>();
        for(var b:data.savingsBenefits()) {
            if(!Objects.equals(b.termsId(),s.appliedTermsId())||!"AUTO_TRANSFER_11".equals(b.conditionCode())
                    ||!Boolean.TRUE.equals(b.maturityRequired())||b.thresholdCount()==null||!rate(b.bonusRate())
                    ||!meetsKnownRecognitionMinimum(b.minimumEligibleAmount(),flow.amount())
                    ||s.subscribedAt()==null||s.maturityDate().isBefore(s.subscribedAt().plusMonths(12)))continue;
            var p=data.savingsBenefitProgress().stream().filter(x->Objects.equals(x.contractId(),s.id())&&Objects.equals(x.benefitId(),b.id())
                    &&Objects.equals(x.termsId(),s.appliedTermsId())&&"CONDITIONAL".equals(x.status())&&x.evaluatedAt()!=null
                    &&!x.evaluatedAt().isAfter(data.dataAsOf())).toList();
            if(p.size()!=1||p.getFirst().recognizedCount()==null||p.getFirst().recognizedCount()!=b.thresholdCount()-1)continue;
            long observed=data.savingsDeposits().stream().filter(x->Objects.equals(x.contractId(),s.id())
                    &&"COMPLETED".equals(x.status())&&"DEPOSIT".equals(x.transactionType())&&"AUTO_TRANSFER".equals(x.transferMethod())
                    &&x.reversalOfId()==null&&x.transactionDate()!=null&&!x.transactionDate().isAfter(today)).count();
            if(observed!=p.getFirst().recognizedCount())continue;
            var deposits=new ArrayList<>(c.deposits());
            deposits.add(new SavingInvestmentCalculator.Deposit(flowRef,date,flow.amount(),false));
            effects.addAll(plannedBonusEffects(p.getFirst(),date,deposits,s.maturityDate(),s.appliedBaseRate(),
                    b.bonusRate(),c.basis(),refs.day(s.maturityDate()),ev.stream().distinct().toList()));
        }
        ev=ev.stream().distinct().toList();String id="calc-"+UUID.randomUUID();
        var op=option(c,"opt-"+flowRef,flowRef,needed,flow.amount(),funding,refs.day(date),
                List.of("고객이 기존 적금 계획 유지 선택 시에만 사용","예정 자동이체 성공·후반부 적립 제한·인정 마감·만기 유지 재확인","우대 차액은 세전 조건부 추정"),effects,id,ev);
        return result(context,"req-"+UUID.randomUUID(),id,"CONDITIONAL",needed,effects,op,null,List.of(),ev);
    }

    /** 데이터 사전: null은 미확인이다. 명시된 유효 최소 인정액(0 포함)만 예정 실제 납입액과 대조한다.
     * 두 KEEP 경로에서 우대 차액만 제한하며, 배분/기본이자/실행 승인 정책에는 사용하지 않는다. */
    static boolean meetsKnownRecognitionMinimum(Long minimum,Long contribution) {
        return minimum!=null && money(minimum) && positive(contribution) && contribution>=minimum;
    }

    /** 인정기간과 마감일 양쪽 경계는 포함한다. null 경계는 기존 정책대로 제한하지 않는다. */
    List<Map<String,Object>> plannedBonusEffects(FinancialSnapshot.SavingsBenefitProgressRow progress,LocalDate date,
            List<SavingInvestmentCalculator.Deposit> deposits,LocalDate maturity,BigDecimal baseRate,
            BigDecimal bonusRate,Integer basis,long comparisonEndDay,List<String> evidence) {
        if(progress.recognitionStartDate()!=null&&date.isBefore(progress.recognitionStartDate())
                ||progress.recognitionEndDate()!=null&&date.isAfter(progress.recognitionEndDate())
                ||progress.deadline()!=null&&date.isAfter(progress.deadline()))return List.of();
        var comparison=calculator.bonusDifference(deposits,maturity,baseRate,bonusRate,basis,true);
        return comparison.bonusDifference()==null?List.of():List.of(effect("BONUS_INTEREST",comparison.bonusDifference(),
                comparisonEndDay,"PRE_TAX","conditional",evidence));
    }

    // 최신 선택 급여 경로는 모든 필수 KEEP을 차감한 서버 예산 없이는 선택 옵션을 생성하지 않는다.
    static Long boundedOptionalBudget(Long initial,Long finalBudget,boolean selectedPrincipalOnly) {
        if(initial==null || initial<0) return null;
        if(finalBudget==null) return selectedPrincipalOnly?null:initial;
        if(finalBudget<0 || finalBudget>initial) return null;
        return finalBudget;
    }

    private Long optionalBudget(FinancialSnapshot data,Long salaryAccount,Long optional,OffsetDateTime at,
                                LocalDate today,LocalDate next,V5References refs,V5CashflowProjection.Projection cashflow) {
        if(!positive(optional))return null;
        var account=data.bankAccounts().stream().filter(a->Objects.equals(a.id(),salaryAccount)).findFirst().orElse(null);
        if(account==null||!"ACTIVE".equals(account.accountStatus())||!"KRW".equals(account.currencyCode())||!Boolean.FALSE.equals(account.isMinus())
                ||!money(account.balance())||!money(account.withdrawableAmount())||account.balanceAsOf()==null||!account.balanceAsOf().isEqual(at))return null;
        String ref=refs.ref("bank",salaryAccount);
        var days=cashflow.calculation().baseline().dailyBalances().stream().filter(b->ref.equals(b.accountRef())).toList();
        long expected=java.time.temporal.ChronoUnit.DAYS.between(today,next);
        if(days.size()!=expected||days.stream().map(LivingCashflowCalculator.DailyBalance::day).distinct().count()!=expected
                ||days.stream().anyMatch(b->b.day()==null||b.day().isBefore(today)||!b.day().isBefore(next)||b.balanceKrw()==null))return null;
        return Math.min(optional,Math.min(account.balance(),account.withdrawableAmount()));
    }

    /** CALC 재개에는 같은 분석에서 combine으로 확정한 Sections를 전달한다. */
    public Map<String,Object> calculate(V5RequestAssembler.Scope scope,FinancialSnapshot data,V5References refs,Prepared prepared,
                                        V5RequestAssembler.Sections combined,String requestId,Map<String,Object> payload) {
        assembler.registerSources(scope,data,refs);
        if(prepared==null||!scope.equals(prepared.scope()))throw new IllegalStateException("저축투자 분석 범위 불일치");
        validateContext(scope,refs,prepared.context());
        var allowedOptions=admittedOptions(prepared,Objects.requireNonNull(combined,"공통 분석 자료 누락").serverFactPack());
        V5Continuation.requireServerRequestId(requestId);
        try {schema.validate("wire-calc",payload);}
        catch(BusinessException e){if(e.getErrorCode()!=ErrorCode.INVALID_INPUT)throw e;return reject(prepared,requestId,"CALC_INPUT_INVALID","CALC 형식 및 범위 확인 필요");}
        if(!refs.evidenceIds().containsAll(strings(payload.get("evidence_ids"))))return reject(prepared,requestId,"CALC_EVIDENCE_INVALID","현재 분석 근거 사용 필요");
        String operation=(String)payload.get("operation");var in=object(payload.get("inputs"));
        LocalDate today=scope.asOf().atZoneSameInstant(SEOUL).toLocalDate();
        if("ASSET_SCORE".equals(operation))return postDepositScore(scope,data,refs,prepared,allowedOptions,requestId,in);
        if(!Set.of("SAVING_CAPACITY","SAVING_EFFECT").contains(operation))return reject(prepared,requestId,"CALC_OPERATION_INVALID","허용된 저축투자 연산 확인 필요");
        long execution=integer(in.get("execution_day"));
        if(execution>=integer(prepared.context().get("next_payday")))return reject(prepared,requestId,"CALC_EXECUTION_DAY_INVALID","다음 급여일 전 실행일 필요");
        var c=contracts(data,refs,bankComplete(data),today).stream().filter(x->Objects.equals(x.ref(),in.get("target_ref"))).findFirst().orElse(null);
        if(c==null)return reject(prepared,requestId,"CALC_TARGET_INVALID","현재 분석의 적금 참조 사용 필요");
        LocalDate date=today.plusDays(execution);
        Long cap=capacity(data,c,date,today);
        if("SAVING_CAPACITY".equals(operation))return result(prepared.context(),requestId,"calc-"+UUID.randomUUID(),
                cap==null?"UNKNOWN":"CONDITIONAL",cap,List.of(),null,null,
                cap==null?blockers("SAVING_CAPACITY_UNKNOWN","적용 한도 또는 완료·예정 실적 확인 필요",c.evidence()):List.of(),c.evidence());
        long amount=integer(in.get("amount_krw")),end=integer(in.get("comparison_end_day"));
        if(end<execution||!Objects.equals(number(prepared.context().get("comparison_end_day")),end))
            return reject(prepared,requestId,"CALC_COMPARISON_END_INVALID","동일 비교 종료일 필요");
        var keep=prepared.calculationResults().stream().filter(r->r.get("option") instanceof Map<?,?> o
                &&allowedOptions.stream().anyMatch(a->Objects.equals(a.get("option_id"),o.get("option_id")))
                &&Objects.equals(o.get("target_ref"),c.ref())&&o.get("obligation_ref")!=null
                &&Objects.equals(number(o.get("new_allocation_krw")),amount)&&Objects.equals(number(o.get("execution_day")),execution)).findFirst().orElse(null);
        if(keep!=null) {
            // 신규 배정액은 5만원이어도 실제 납입액은 기존 확보금 포함 30만원이다.
            // 검증된 계약 만기 우대 효과는 실제 종료일을 유지한다. 공통 기간 순효과로 합산하지 않는다.
            var effects=maps(keep.get("effects"));
            var limits=new ArrayList<>(blockers("SAVING_NET_EFFECT_UNKNOWN","예정 인정·세율 및 만기 유지 확인 필요",c.evidence()));
            if(effects.stream().anyMatch(e->!Objects.equals(number(e.get("comparison_end_day")),end)))
                limits.addAll(blockers("SAVING_TERM_END_MISMATCH","계약 만기 효과는 별도 기간의 조건부 참고값이며 공통 비교 기간의 순효과가 아닙니다.",c.evidence()));
            return result(prepared.context(),requestId,"calc-"+UUID.randomUUID(),effects.isEmpty()?"UNKNOWN":"CONDITIONAL",null,effects,null,null,
                    limits,strings(keep.get("evidence_refs")));
        }
        if(cap!=null&&amount>cap||prepared.optionalBudget()!=null&&amount>prepared.optionalBudget())
            return reject(prepared,requestId,"CALC_AMOUNT_INVALID","월 납입 한도 및 선택 예산 확인 필요");
        boolean allowed=allowedOptions.stream().anyMatch(o->"SAVING_DEPOSIT".equals(o.get("purpose"))
                &&Objects.equals(c.ref(),o.get("target_ref"))&&o.get("obligation_ref")==null
                &&Objects.equals(execution,number(o.get("execution_day")))
                &&amount>=integer(object(o.get("amount_range")).get("min_krw"))
                &&amount<=integer(object(o.get("amount_range")).get("max_krw")));
        if(!allowed)return reject(prepared,requestId,"CALC_AMOUNT_INVALID","확인된 납입 후보의 신규 금액과 실행일을 사용해 주세요");
        if(!positive(cap)||!c.wonProduct()||!positive(prepared.optionalBudget())||!c.termsKnown())
            return result(prepared.context(),requestId,"calc-"+UUID.randomUUID(),"UNKNOWN",null,List.of(),null,null,
                    blockers("SAVING_TERMS_UNKNOWN","추가 납입 조건 확인 필요",c.evidence()),c.evidence());
        // 공통 비교 종료일을 만기일/지급일로 바꾸지 않는다. 이자는 실제 계약 만기 기준으로만 계산한다.
        LocalDate maturity=c.source().maturityDate();
        if(maturity==null||!date.isBefore(maturity))
            return result(prepared.context(),requestId,"calc-"+UUID.randomUUID(),"UNKNOWN",null,List.of(),null,null,
                    blockers("SAVING_TERM_END_UNKNOWN","계약 만기와 납입 가능 기간 확인 필요",c.evidence()),c.evidence());
        var interest=calculator.interest(List.of(new SavingInvestmentCalculator.Deposit("proposed",date,amount,false)),
                maturity,c.source().appliedBaseRate(),c.basis(),true,c.source().taxRate());
        if(interest==null)return result(prepared.context(),requestId,"calc-"+UUID.randomUUID(),"UNKNOWN",null,List.of(),null,null,
                blockers("SAVING_INTEREST_UNKNOWN","고객 적용 이자 기준 확인 필요",c.evidence()),c.evidence());
        var maturityEffect=maturityEffects(interest,refs.day(maturity),end,c.evidence());
        var limits=new ArrayList<>(blockers("SAVING_NET_EFFECT_UNKNOWN","과세율·실제 세금 절사 및 만기 유지 확인 필요",c.evidence()));
        if(maturityEffect.comparableAmount()==null)
            limits.addAll(blockers("SAVING_TERM_END_MISMATCH","계약 만기 효과는 별도 기간의 조건부 참고값이며 공통 비교 기간의 순효과가 아닙니다.",c.evidence()));
        return result(prepared.context(),requestId,"calc-"+UUID.randomUUID(),"CONDITIONAL",maturityEffect.comparableAmount(),maturityEffect.effects(),null,null,
                limits,c.evidence());
    }

    /** #134: 기존 자동납입 KEEP의 정확한 예정 회차에 대한 조건부 기본이자. 신규 납입 옵션을 만들지 않는다. */
    List<Map<String,Object>> scheduledContributionEffects(V5RequestAssembler.Scope scope,FinancialSnapshot data,
            V5References refs,Prepared prepared,Map<String,Object> item) {
        if (!scope.equals(prepared.scope()) || !AnalysisCandidateVerifier.isScheduledSaving(item)
                || !List.of().equals(item.get("existing_funding"))) return List.of();
        validateContext(scope,refs,prepared.context());
        var today=scope.asOf().atZoneSameInstant(SEOUL).toLocalDate();
        var contracts=contracts(data,refs,bankComplete(data),today).stream()
                .filter(c->Objects.equals(c.ref(),item.get("target_ref"))
                        && Objects.equals(c.accountRef(),item.get("account_ref"))).toList();
        if (contracts.size()!=1) return List.of();
        var c=contracts.getFirst();
        var s=c.source();
        if (!c.termsKnown() || !c.historyKnown() || !money(s.monthlyDepositLimit())) return List.of();
        var flows=data.plannedCashflows().stream().filter(f->Objects.equals(f.savingsContractId(),s.id())
                && Objects.equals(refs.ref("flow",f.id()),item.get("obligation_ref"))).toList();
        if (flows.size()!=1) return List.of();
        var f=flows.getFirst();
        LocalDate date=f.expectedProcessingDate();
        Long principal=number(item.get("new_allocation_krw"));
        if (date==null || date.isBefore(today) || !date.isBefore(s.maturityDate())
                || !Objects.equals(Long.valueOf(refs.day(date)),number(item.get("execution_day")))
                || !positive(principal) || !Objects.equals(principal,f.amount())
                || !Objects.equals(principal,number(item.get("execution_total_krw")))
                || !Objects.equals(f.paymentAccountId(),s.paymentAccountId()) || !"SCHEDULED".equals(f.status())
                || !"AUTO_TRANSFER".equals(f.sourceKind()) || f.autoTransferId()==null
                || f.matchedTransactionId()!=null || f.processedAt()!=null) return List.of();
        // 완료 내역 전체와 잔액이 대조된 경우만, 실제 처리월의 기준일 현재 완료액을 계산한다.
        // 다음 달 처리 회차의 기준일 현재 완료액은 0일 수 있지만 미래 추가 납입은 아직 모른다.
        // 이는 예정 KEEP의 조건부 만기 효과에만 적용하며 미래 월의 신규 납입 가능 한도를 확정하지 않는다.
        Long month=0L;
        for (var completed:c.deposits()) {
            if (YearMonth.from(completed.day()).equals(YearMonth.from(date)))
                month=sum(month,completed.principal());
        }
        for (var other:data.plannedCashflows()) if (Objects.equals(other.savingsContractId(),s.id())
                && !"CANCELLED".equals(other.status()) && !"PAID".equals(other.status())) {
            if (other.expectedProcessingDate()==null) return List.of();
            if (YearMonth.from(other.expectedProcessingDate()).equals(YearMonth.from(date))) month=sum(month,other.amount());
        }
        if (!money(month) || month>s.monthlyDepositLimit()) return List.of();
        // 자유적금 후반부 한도/인정 조건이 불명확하면 효과를 표시하지 않는다.
        if (c.freeProduct() && !date.isBefore(s.subscribedAt().plusDays(
                java.time.temporal.ChronoUnit.DAYS.between(s.subscribedAt(),s.maturityDate())*2/3))
                && (!money(c.balance()) || month>c.balance()/2)) return List.of();
        var interest=calculator.interest(List.of(new SavingInvestmentCalculator.Deposit(
                (String)item.get("obligation_ref"),date,principal,false)),s.maturityDate(),s.appliedBaseRate(),c.basis(),true,s.taxRate());
        if (interest==null) return List.of();
        var evidence=new LinkedHashSet<>(c.evidence());
        evidence.addAll(strings(item.get("evidence_refs")));
        var effects=new ArrayList<>(maturityEffects(interest,refs.day(s.maturityDate()),integer(prepared.context().get("comparison_end_day")),
                List.copyOf(evidence)).effects());
        // 기존 S13의 11회 인정 모의 비교기를 재사용한다. 계약 전체 우대 차액을 한 회차에만 연결한다.
        // 여러 미래 회차/복수 우대 조건이면 합산 또는 중복 표시하지 않는다.
        if (c.freeProduct() && data.plannedCashflows().stream().filter(other->Objects.equals(other.savingsContractId(),s.id())
                && !"CANCELLED".equals(other.status()) && !"PAID".equals(other.status())).count()==1
                && Objects.equals(f.amount(),s.plannedMonthlyAmount())
                && !s.maturityDate().isBefore(s.subscribedAt().plusMonths(12))) {
            var benefits=data.savingsBenefits().stream().filter(v->Objects.equals(v.termsId(),s.appliedTermsId())
                    && "AUTO_TRANSFER_11".equals(v.conditionCode()) && Boolean.TRUE.equals(v.maturityRequired())
                    && v.thresholdCount()!=null && v.thresholdCount()>0 && rate(v.bonusRate())).toList();
            if (benefits.size()==1) {
                var bonus=benefits.getFirst();
                var progress=data.savingsBenefitProgress().stream().filter(p->Objects.equals(p.contractId(),s.id())
                        && Objects.equals(p.benefitId(),bonus.id()) && Objects.equals(p.termsId(),s.appliedTermsId())
                        && "CONDITIONAL".equals(p.status()) && Set.of("MOCK","CUSTOMER_CONFIRMED").contains(Objects.toString(p.sourceType(),""))
                        && p.evaluatedAt()!=null && !p.evaluatedAt().isAfter(scope.asOf())).toList();
                if (meetsKnownRecognitionMinimum(bonus.minimumEligibleAmount(),principal)
                        && progress.size()==1 && Objects.equals(progress.getFirst().recognizedCount(),bonus.thresholdCount()-1)
                        && data.savingsDeposits().stream().filter(d->Objects.equals(d.contractId(),s.id())
                                && "COMPLETED".equals(d.status()) && "DEPOSIT".equals(d.transactionType())
                                && "AUTO_TRANSFER".equals(d.transferMethod()) && d.reversalOfId()==null
                                && d.transactionDate()!=null && !d.transactionDate().isAfter(today)).count()==progress.getFirst().recognizedCount()) {
                    var deposits=new ArrayList<>(c.deposits());
                    deposits.add(new SavingInvestmentCalculator.Deposit((String)item.get("obligation_ref"),date,principal,false));
                    effects.addAll(plannedBonusEffects(progress.getFirst(),date,deposits,s.maturityDate(),s.appliedBaseRate(),
                            bonus.bonusRate(),c.basis(),refs.day(s.maturityDate()),List.copyOf(evidence)));
                }
            }
        }
        return List.copyOf(effects);
    }

    private Map<String,Object> postDepositScore(V5RequestAssembler.Scope scope,FinancialSnapshot data,V5References refs,Prepared prepared,
            List<Map<String,Object>> allowedOptions,String requestId,Map<String,Object> in) {
        // 원금 이동 검증 전에는 전체 후보의 미래 점수를 확정하지 않는다.
        // 정확히 하나의 검증된 증권 입금 또는 적금 후보만 단독 이체로 비교한다.
        var items=maps(in.get("items"));
        if(items.size()!=1)return result(prepared.context(),requestId,"calc-"+UUID.randomUUID(),"UNKNOWN",null,List.of(),null,null,
                blockers("ASSET_SCORE_PLAN_VALIDATION_REQUIRED","전체 후보의 출금·소비·상환 반영 검산 필요",List.of()),List.of());
        var item=items.getFirst();
        var matches=allowedOptions.stream().filter(o->Objects.equals(o.get("purpose"),item.get("category"))
                &&Objects.equals(o.get("account_ref"),item.get("account_ref"))&&Objects.equals(number(o.get("execution_day")),number(item.get("execution_day")))
                &&strings(item.get("evidence_ids")).containsAll(strings(o.get("evidence_ids")))
                &&number(item.get("amount_krw"))>=number(object(o.get("amount_range")).get("min_krw"))
                &&number(item.get("amount_krw"))<=number(object(o.get("amount_range")).get("max_krw"))).toList();
        if(matches.size()!=1)return reject(prepared,requestId,"CALC_TARGET_INVALID","유일하게 검증된 입금 후보를 사용해 주세요");
        var o=matches.getFirst();
        if(!"SECURITIES_DEPOSIT".equals(o.get("purpose"))||!Boolean.TRUE.equals(prepared.savingInvestment().get("salary_already_in_assets")))
            return result(prepared.context(),requestId,"calc-"+UUID.randomUUID(),"UNKNOWN",null,List.of(),null,null,
                    blockers("ASSET_SCORE_SOURCE_UNKNOWN","신규 배정 및 기존 확보금의 자산 포함 관계 확인 필요",strings(o.get("evidence_ids"))),strings(o.get("evidence_ids")));
        var current=scores.snapshot(data,scope.asOf(),bankComplete(data),secComplete(data)).result();
        // #56(12/02): 입출금 통장은 모두 분모 제외액이다. 출금 계좌 잔액이 제외액으로 확인될 때만 예수금(1점)으로 옮긴다.
        var account=data.bankAccounts().stream().filter(a->Objects.equals(refs.ref("bank",a.id()),o.get("account_ref"))).findFirst().orElse(null);
        long transfer=integer(item.get("amount_krw"));
        boolean free=account!=null&&"KRW".equals(account.currencyCode())&&money(account.balance())&&transfer<=account.balance();
        var ev=strings(o.get("evidence_ids"));
        // 현재 분류액이 0원(점수 null)이어도 조회가 완료됐으면 이체 후 점수를 계산한다. 미완료는 hypotheticalTransfer가 거른다.
        if(!free)return result(prepared.context(),requestId,"calc-"+UUID.randomUUID(),"UNKNOWN",null,List.of(),null,null,
                blockers("ASSET_SCORE_SOURCE_UNKNOWN","출금 계좌 잔액 확인 필요",ev),ev);
        var after=scores.hypotheticalTransfer(current,transfer,null,AssetCompositionCalculator.TransferSource.EXCLUDED_BANK_CASH);
        if(after.score()==null)return result(prepared.context(),requestId,"calc-"+UUID.randomUUID(),"UNKNOWN",null,List.of(),null,null,
                blockers("ASSET_SCORE_SOURCE_UNKNOWN","제외된 입출금 잔액 확인 필요",ev),ev);
        var all=new LinkedHashSet<>(strings(prepared.currentAssetScore().get("evidence_ids")));all.addAll(ev);
        var effect=row("metric","POST_DEPOSIT_SCORE","amount_krw",null,"score",after.score(),"comparison_end_day",number(item.get("execution_day")),
                "tax_basis","UNKNOWN","certainty","conditional","evidence_refs",List.copyOf(all));
        return result(prepared.context(),requestId,"calc-"+UUID.randomUUID(),"CONDITIONAL",null,List.of(effect),null,
                scoreMap(after,List.copyOf(all),"evidence_refs"),List.of(),List.copyOf(all));
    }

    public V5RequestAssembler.Sections combine(V5RequestAssembler.Scope scope,V5References refs,V5RequestAssembler.Sections base,Prepared prepared) {
        if(!scope.equals(prepared.scope()))throw new IllegalStateException("저축투자 분석 범위 불일치");
        refs.requireScope(scope.authenticatedUserId(),scope.runId(),scope.dataVersion(),scope.asOf());
        var calculations=new ArrayList<>(base.calculationResults());
        Map<String,Object> fact=null;
        if(base.serverFactPack()!=null) {
            fact=schema.readObject(schema.writeJson(base.serverFactPack()));
            var facts=object(fact.get("facts"));facts.put("current_asset_score",prepared.currentAssetScore());
            var options=new ArrayList<>(maps(fact.get("options")));
            if(options.stream().anyMatch(o->Set.of("SAVING_DEPOSIT","SECURITIES_DEPOSIT").contains(o.get("purpose"))))
                throw new IllegalStateException("저축투자 후보 중복");
            long budget=integer(fact.get("discretionary_krw"));
            // 기존 의무 및 선택 가능 원금은 #20/#55 계산을 그대로 유지한다.
            if(prepared.optionalBudget()==null&&budget>0||prepared.optionalBudget()!=null&&budget>prepared.optionalBudget())
                throw new IllegalStateException("공통 선택 예산 상한 불일치");
            for(var o:prepared.options())if(integer(o.get("new_allocation_krw"))<=budget)options.add(o);
            fact.put("options",options);
            var unknowns=new LinkedHashSet<>(maps(fact.get("unknowns")));unknowns.addAll(prepared.unknowns());
            fact.put("unknowns",List.copyOf(unknowns));fact.put("evidence_ids",refs.evidenceIds().stream().sorted().toList());
            V5Continuation.validateServerSchema(schema,"wire-fact-pack",fact);
            V5RequestAssembler.verifyEvidence(fact,refs.evidenceIds());
        }
        // 후보와 선계산은 동일한 최종 선택 예산을 적용한다. 후보 없는 계산은 유지한다.
        var admitted=admittedOptions(prepared,fact);
        for(var calculation:prepared.calculationResults()) {
            if(calculation.get("option")==null||admitted.stream().anyMatch(o->
                    Objects.equals(o.get("option_id"),object(calculation.get("option")).get("option_id"))))calculations.add(calculation);
        }
        V5RequestAssembler.verifyEvidence(calculations,refs.evidenceIds());
        return new V5RequestAssembler.Sections(base.completedSalaryCycles(),base.plannedFlows(),base.cardBills(),base.priorUnexecuted(),
                base.forecastPolicyRef(),base.debt(),prepared.savingInvestment(),base.availableAllocationKrw(),fact,List.copyOf(calculations));
    }

    private static List<Map<String,Object>> admittedOptions(Prepared prepared,Map<String,Object> fact) {
        if(fact==null)return List.of();
        long budget=integer(fact.get("discretionary_krw"));
        var ids=new HashSet<Object>();
        for(var option:maps(fact.get("options")))ids.add(option.get("option_id"));
        return prepared.options().stream().filter(o->integer(o.get("new_allocation_krw"))<=budget
                &&ids.contains(o.get("option_id"))).toList();
    }

    private void validateContext(V5RequestAssembler.Scope scope,V5References refs,Map<String,Object> context) {
        V5Continuation.validateServerSchema(schema,"internal/context",context);
        refs.requireScope(scope.authenticatedUserId(),scope.runId(),scope.dataVersion(),scope.asOf());
        if(!scope.runId().toString().equals(context.get("run_id"))||scope.dataVersion()!=integer(context.get("data_version"))
                ||integer(context.get("next_payday"))<=0||integer(context.get("next_payday"))>366)
            throw new IllegalStateException("저축투자 계산 문맥 불일치");
    }
    private Map<String,Object> option(Contract c,String id,String flow,long amount,long total,List<Map<String,Object>> funding,int day,
            List<String> conditions,List<Map<String,Object>> effects,String calcId,List<String> evidence) {
        return row("option_id",id,"alternative_group","saving-"+c.ref(),"scenario_id",null,"purpose","SAVING_DEPOSIT",
                "target_ref",c.ref(),"account_ref",c.accountRef(),"obligation_ref",flow,"new_allocation_krw",amount,
                "existing_funding",funding,"execution_total_krw",total,"execution_day",day,"available_from_day",0,
                "deadline_day",null,"quote_ref",null,"conditions",conditions,"effects",effects,"calculation_refs",List.of(calcId),
                "evidence_refs",evidence,"certainty","conditional","validation_status","CONDITIONAL",
                "amount_range",row("min_krw",amount,"max_krw",amount,"step_krw",1));
    }
    private void addOption(Map<String,Object> result,List<Map<String,Object>> calculations,List<Map<String,Object>> options) {
        calculations.add(result);
        var option=new LinkedHashMap<>(object(result.get("option")));
        option.put("evidence_ids",option.remove("evidence_refs"));
        option.put("effects",maps(option.get("effects")).stream().map(e->{var copy=new LinkedHashMap<>(e);copy.put("evidence_ids",copy.remove("evidence_refs"));return copy;}).toList());
        options.add(option);
    }
    private Map<String,Object> result(Map<String,Object> ctx,String req,String id,String status,Long amount,List<Map<String,Object>> effects,
            Map<String,Object> option,Map<String,Object> score,List<Map<String,Object>> blockers,List<String> evidence) {
        var result=row("request_id",req,"calculation_id",id,"context",ctx,"status",status,"amount_krw",amount,"effects",effects,"option",option,
                "forecast",null,"asset_score",score,"blockers",blockers,"evidence_refs",evidence);
        V5Continuation.validateServerSchema(schema,"internal/calculation-result",result);return result;
    }
    private Map<String,Object> reject(Prepared p,String req,String code,String message) {return V5Continuation.rejectedCalculation(schema,p.context(),req,code,message);}
    private static List<Map<String,Object>> blockers(String code,String msg,List<String> ev){return List.of(row("code",code,"message",msg,"evidence_refs",ev));}
    record MaturityEffects(Long comparableAmount,List<Map<String,Object>> effects) {}
    static MaturityEffects maturityEffects(SavingInvestmentCalculator.Interest interest,long maturityDay,long end,List<String> evidence) {
        var effects=new ArrayList<Map<String,Object>>();
        effects.add(effect("GENERAL_INTEREST",interest.preTax(),maturityDay,"PRE_TAX","conditional",evidence));
        if(interest.afterTax()!=null)
            effects.add(effect("OTHER",interest.afterTax(),maturityDay,"AFTER_TAX","estimated",evidence));
        // 비교 기간이 다른 경우 공통 기간의 amount_krw를 채우지 않는다.
        return new MaturityEffects(maturityDay==end?interest.preTax():null,List.copyOf(effects));
    }
    private static Map<String,Object> effect(String metric,long amount,long end,String tax,String certainty,List<String> ev) {
        return row("metric",metric,"amount_krw",amount,"score",null,"comparison_end_day",end,"tax_basis",tax,"certainty",certainty,"evidence_refs",ev);
    }
    private static Map<String,Object> scoreMap(AssetCompositionCalculator.Result r,List<String> ev,String evidenceKey) {
        return row("score",r.score(),"classified_amount_krw",r.classified()==null?0L:r.classified(),"unclassified_amount_krw",r.unclassified(),
                "distribution",r.distribution().stream().map(x->row("score",x.score(),"amount_krw",x.amount())).toList(),evidenceKey,ev);
    }
    private List<String> evidence(V5References refs,String ref,String type,Integer day,String certainty,String summary) {
        String id="ev-"+ref;
        return refs.evidenceIds().contains(id)?List.of(id):refs.evidence(ref,type,day,certainty,summary);
    }
    private Map<String,Object> rules(ProductTermsRow t) {
        if(t==null||t.rulesJson()==null)return Map.of();
        try{return schema.readObject(t.rulesJson());}catch(BusinessException e){return Map.of();}
    }
    @SuppressWarnings("unchecked") private static Map<String,Object> object(Object x){return x instanceof Map<?,?>?(Map<String,Object>)x:Map.of();}
    private static List<Map<String,Object>> maps(Object x){return x instanceof List<?> list?list.stream().map(V5SavingInvestmentAnalysis::object).toList():List.of();}
    private static List<String> strings(Object x){return x instanceof List<?> list?list.stream().map(String.class::cast).toList():List.of();}
    private static Long number(Object x){if(!(x instanceof Number n))return null;try{return new BigDecimal(n.toString()).longValueExact();}catch(ArithmeticException e){return null;}}
    private static long integer(Object x){Long n=number(x);if(n==null)throw new IllegalStateException("서버 정수 계산값 불일치");return n;}
}
