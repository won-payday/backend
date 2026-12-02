package com.won.payday.global.domain;

import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.ai.service.FinancialDataQueryService;
import com.won.payday.ai.service.V5CashflowProjection;
import com.won.payday.ai.service.V5DebtProjection;
import com.won.payday.ai.service.V5DebtAnalysis;
import com.won.payday.ai.service.V5Continuation;
import com.won.payday.ai.service.V5ModelGateway;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.service.LivingCashflowCalculator;
import com.won.payday.ai.service.V5RequestAssembler;
import com.won.payday.ai.service.V5References;
import com.won.payday.ai.service.DebtRepaymentCalculator;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;
import com.won.payday.account.repository.SavingsDepositRepository;
import com.won.payday.allocation.repository.FundReservationRepository;
import com.won.payday.mydata.repository.FinanceConnectionRepository;
import com.won.payday.mydata.repository.FinanceSyncRepository;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.product.repository.ProductScoreEvidenceRepository;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.account.repository.CardBillRepository;
import com.won.payday.account.repository.LoanRepository;
import com.won.payday.account.repository.LoanRepaymentQuoteRepository;
import com.won.payday.account.repository.SecuritiesHoldingRepository;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.product.repository.ProductTermsRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
    "spring.jpa.hibernate.ddl-auto=update",
    "spring.jpa.properties.hibernate.hbm2ddl.halt_on_error=true",
    "spring.sql.init.mode=never",
    "spring.ai.model.chat=none"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named = "PAYDAY_JPA_INTEGRATION_TEST", matches = "true")
@Transactional(readOnly = true)
class SeedJpaReadIntegrationTest {
    // #60의 승인·병합된 합성 원천과 정적 검증 값의 고정본을 읽는다.
    // 이 테스트는 DB 적재/조회 보존 검증이며 금융 계산 자체의 독립 검산이 아니다.
    private static final SeedExpectations EXPECTED = loadExpectations();

    private record SeedExpectations(
        Map<String, String> provenance,
        long totalTables, long totalRows, Map<String, Long> tableCounts,
        List<String> loginIds, Map<String, OwnerCounts> ownerCounts,
        AccountExpectation salaryAccount,
        Map<String, ReservationExpectation> reservations,
        Map<String, ScoreExpectation> scoreEvidence,
        Map<String, String> holdingEvidence,
        Map<String, CardBillExpectation> cardBillInclusion
    ) {}
    private record OwnerCounts(int bankAccounts, int bankTransactions, int loans, int quotes, int holdings) {}
    private record AccountExpectation(String key, long balance, long withdrawableAmount) {}
    private record ReservationExpectation(String key, long remainingAmount, String sourceType) {}
    private record ScoreExpectation(int grade, int internalScore) {}
    private record CardBillExpectation(String key, long confirmedAmount, long paidAmount,
                                       long unpaidAmount, boolean unpaidInConfirmedAmount) {}

    private static SeedExpectations loadExpectations() {
        try (var input = SeedJpaReadIntegrationTest.class.getResourceAsStream(
                "/fixtures/verification/v2.1/seed-read-expected.json")) {
            if (input == null) {
                throw new IllegalStateException("Seed 조회 기대값 fixture 누락");
            }
            return JsonMapper.builder().build().readValue(input, SeedExpectations.class);
        } catch (Exception e) {
            throw new IllegalStateException("Seed 조회 기대값 fixture 읽기 실패", e);
        }
    }

    @DynamicPropertySource
    static void localDatabase(DynamicPropertyRegistry registry) {
        String url = System.getenv("PAYDAY_JPA_TEST_DB_URL");
        if (!"jdbc:postgresql://localhost:5432/payday_seed_review".equals(url)
            && !"jdbc:postgresql://127.0.0.1:5432/payday_seed_review".equals(url)) {
            throw new IllegalStateException("개인 또는 격리 CI의 payday_seed_review DB만 사용 가능");
        }
        String username = System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password = System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if (username == null || password == null) {
            throw new IllegalStateException("검증 DB 계정 환경변수 필요");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> username);
        registry.add("spring.datasource.password", () -> password);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired PaydayUserRepository users;
    @Autowired BankAccountRepository accounts;
    @Autowired CardBillRepository cardBills;
    @Autowired BankTransactionRepository transactions;
    @Autowired LoanRepository loans;
    @Autowired LoanRepaymentQuoteRepository quotes;
    @Autowired SecuritiesHoldingRepository holdings;
    @Autowired ProductTermsRepository terms;
    @Autowired SavingsDepositRepository deposits;
    @Autowired FundReservationRepository reservations;
    @Autowired FinanceConnectionRepository connections;
    @Autowired FinanceSyncRepository syncs;
    @Autowired PaydaySettingRepository settings;
    @Autowired ProductScoreEvidenceRepository scoreEvidence;
    @Autowired FinancialDataQueryService financialData;
    @Autowired V5CashflowProjection cashflowProjection;
    @Autowired V5DebtProjection debtProjection;
    @Autowired V5DebtAnalysis debtAnalysis;
    @Autowired V5Continuation continuation;
    @Autowired V5WireGuard wireGuard;
    @Autowired V5RequestAssembler assembler;
    @Autowired com.won.payday.ai.service.V5SavingInvestmentAnalysis savingAnalysis;
    @Autowired V5JsonSchemaValidator schema;

    @Test
    @DisplayName("Hibernate 재기동 후 v2.1 Seed의 40개 테이블 및 총 515행 검증")
    void seededTableCounts() {
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        var tables = jdbc.queryForList(
            "SELECT table_name::text FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'",
            String.class);
        assertEquals(EXPECTED.totalTables(), tables.size());
        assertEquals(EXPECTED.tableCounts().keySet(), new java.util.HashSet<>(tables));
        long totalRows = 0;
        for (var entry : EXPECTED.tableCounts().entrySet()) {
            String table = entry.getKey();
            assertTrue(table.matches("[a-z][a-z0-9_]*"), "검증용 테이블 이름");
            long actual = jdbc.queryForObject("SELECT COUNT(*) FROM public." + table, Long.class);
            assertEquals(entry.getValue().longValue(), actual, table);
            totalRows += actual;
        }
        assertEquals(EXPECTED.totalRows(), totalRows);
    }

    @Test
    @DisplayName("대표 고객의 금융정보를 조회하고 다른 고객의 ID 조회를 차단한다")
    void readByOwner() {
        Long p01 = users.findByLoginId("P01").orElseThrow().getId();
        Long p02 = users.findByLoginId("P02").orElseThrow().getId();
        assertNotEquals(p01, p02);
        var owned = accounts.findAllOwnedByUserId(p01);
        var p01Expected = EXPECTED.ownerCounts().get("P01");
        var p02Expected = EXPECTED.ownerCounts().get("P02");
        assertEquals(p01Expected.bankAccounts(), owned.size());
        var salary = owned.stream().filter(a -> EXPECTED.salaryAccount().key().equals(a.getSourceAccountKey()))
            .findFirst().orElseThrow();
        assertEquals(EXPECTED.salaryAccount().balance(), salary.getBalance().longValue());
        assertEquals(EXPECTED.salaryAccount().withdrawableAmount(), salary.getWithdrawableAmount().longValue());
        assertTrue(accounts.findOwnedById(salary.getId(), p02).isEmpty());
        assertEquals(p01Expected.bankTransactions(), transactions.findAllOwnedByUserId(p01).size());
        assertEquals(p02Expected.loans(), loans.findAllOwnedByUserId(p02).size());
        assertEquals(p01Expected.loans(), loans.findAllOwnedByUserId(p01).size());
        assertEquals(p01Expected.quotes(), quotes.findAllOwnedByUserId(p01).size());
        assertEquals(p01Expected.holdings(), holdings.findAllOwnedByUserId(p01).size());
        assertEquals(p02Expected.quotes(), quotes.findAllOwnedByUserId(p02).size());
        assertTrue(terms.findAll().stream().allMatch(t -> t.getRulesJson() != null
            && t.getRulesJson().stripLeading().startsWith("{")));
    }

    @Test
    @DisplayName("다섯 고객의 미확인 설정과 적금 납입 조회 근거를 Repository에서 확인한다")
    void readsV21FinancialRows() {
        for (String persona : EXPECTED.loginIds()) {
            long user = users.findByLoginId(persona).orElseThrow().getId();
            assertFalse(accounts.findAllOwnedByUserId(user).isEmpty(), persona);
            var setting = settings.findAllOwnedByUserId(user);
            assertEquals(1, setting.size(), persona);
            assertNull(setting.getFirst().getLivingAccountId(), persona);
            assertNull(setting.getFirst().getSalaryNotificationEnabled(), persona);
            assertTrue(connections.findAllOwnedByUserId(user).stream().noneMatch(c -> "CONNECTED".equals(c.getStatus().name())), persona);
            for (var deposit : deposits.findAllOwnedByUserId(user)) {
                var sync = syncs.findOwnedById(deposit.getSyncId(), user).orElseThrow();
                assertFalse(deposit.getTransactionDate().isBefore(sync.getRangeStart()));
                assertFalse(deposit.getTransactionDate().isAfter(sync.getRangeEnd()));
            }
        }
        assertEquals(EXPECTED.tableCounts().get("savings_deposit").longValue(), deposits.count());
    }

    @Test
    @DisplayName("기존 시연 청구 네 건의 미납 포함 관계만 JPA에 저장된다")
    void readsDemoCardBillInclusion() {
        for (String persona : EXPECTED.loginIds()) {
            long user = users.findByLoginId(persona).orElseThrow().getId();
            var expected = EXPECTED.cardBillInclusion().get(persona);
            var bills = cardBills.findAllOwnedByUserId(user);
            var marked = bills.stream().filter(b -> b.getUnpaidInConfirmedAmount() != null).toList();
            if (expected == null) {
                assertTrue(marked.isEmpty(), persona);
                continue;
            }
            assertEquals(1, marked.size(), persona);
            var bill = marked.getFirst();
            assertEquals(expected.key(), bill.getSourceBillKey());
            assertEquals(expected.confirmedAmount(), bill.getConfirmedAmount().longValue());
            assertEquals(expected.paidAmount(), bill.getPaidAmount().longValue());
            assertEquals(expected.unpaidAmount(), bill.getUnpaidAmount().longValue());
            assertEquals(expected.unpaidInConfirmedAmount(), bill.getUnpaidInConfirmedAmount());
            assertEquals("CONFIRMED", bill.getStatus().name());
        }
    }

    @Test
    @DisplayName("기존 확보금 및 위험등급 점수 근거의 소유권과 원본 상태를 보존한다")
    void readsExistingFundsAndScoreEvidence() {
        long p01 = users.findByLoginId("P01").orElseThrow().getId();
        long p04 = users.findByLoginId("P04").orElseThrow().getId();
        for (String persona : EXPECTED.reservations().keySet()) {
            long user = users.findByLoginId(persona).orElseThrow().getId();
            var expected = EXPECTED.reservations().get(persona);
            var funds = reservations.findAllOwnedByUserId(user);
            assertEquals(1, funds.size());
            var fund = funds.getFirst();
            assertEquals(expected.key(), fund.getReservationKey());
            assertEquals(expected.remainingAmount(), fund.getRemainingAmount().longValue());
            assertEquals(expected.sourceType(), fund.getSourceType().name());
            long other = user == p01 ? p04 : p01;
            assertTrue(reservations.findOwnedById(fund.getId(), other).isEmpty());
        }
        assertEquals(EXPECTED.scoreEvidence().size(), scoreEvidence.count());
        var ownedHoldings = holdings.findAllOwnedByUserId(p01);
        assertEquals(EXPECTED.holdingEvidence().keySet(),
            ownedHoldings.stream().map(h -> h.getSourceHoldingKey()).collect(java.util.stream.Collectors.toSet()));
        for (var holding : ownedHoldings) {
            // 점수 근거는 공개 상품 마스터다. 고객 보유 항목 자체는 위에서 소유권 조회로 확인했다.
            var evidence = scoreEvidence.findById(holding.getScoreEvidenceId()).orElseThrow();
            String expectedKey = EXPECTED.holdingEvidence().get(holding.getSourceHoldingKey());
            assertEquals(expectedKey, evidence.getEvidenceKey());
            var expected = EXPECTED.scoreEvidence().get(expectedKey);
            assertEquals(holding.getProductId(), evidence.getProductId());
            assertEquals(expected.grade(), holding.getRiskGrade().intValue());
            assertEquals(expected.grade(), evidence.getOfficialRiskGrade().intValue());
            assertEquals(expected.internalScore(), evidence.getInternalScore().intValue());
        }
        // TODO: 기대값 팀 확인 필요 — 신규 점수 계산 정책의 독립 검산은 #56/#58에서 수행.
        // 현재는 validation.json에 명시된 상품별 저장 점수만 대조한다.
        assertTrue(connections.findAllOwnedByUserId(p04).stream().anyMatch(c -> "NOT_CONNECTED".equals(c.getStatus().name())));
    }

    @Test
    @DisplayName("실제 격리 Seed의 대출 조회·예정 납부·견적 및 소유권을 계산 서비스에 연결한다")
    void readsAndProjectsDebt() throws Exception {
        var asOf=OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
        var next=LocalDate.parse("2026-12-24");
        Map<String,Object> expected;
        try (var in=getClass().getResourceAsStream("/fixtures/verification/v1/expected-results.json")) {
            expected=schema.readObject(new String(java.util.Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
        }
        var cases=(List<?>)expected.get("cases");
        var l04=(Map<?,?>)cases.stream().map(x->(Map<?,?>)x).filter(x->"L04".equals(x.get("id")))
                .findFirst().orElseThrow().get("expected");
        var c09=(Map<?,?>)cases.stream().map(x->(Map<?,?>)x).filter(x->"C09".equals(x.get("id")))
                .findFirst().orElseThrow().get("expected");
        for (String persona : List.of("P01","P02","P03","P05")) {
            long id=users.findByLoginId(persona).orElseThrow().getId();
            var data=financialData.read(id,asOf);
            var scope=new V5RequestAssembler.Scope(id,UUID.randomUUID(),1L,asOf);
            var refs=new V5References(id,scope.runId(),1L,asOf);
            if ("P02".equals(persona) || "P05".equals(persona)) {
                var result=debtProjection.project(scope,data,refs,next,null);
                assertEquals(c09.get("P02".equals(persona)?"successEmpty":"failed"),result.lookup().name());
                if ("P02".equals(persona)) assertEquals(0L,result.mandatoryNewKrw());
                else assertNull(result.mandatoryNewKrw());
                assertTrue(result.quotes().isEmpty());
                continue;
            }
            var salary=data.bankTransactions().stream().filter(t->"SALARY".equals(t.category())
                    && "CONFIRMED".equals(t.classificationStatus()) && "CONFIRMED".equals(t.dedupStatus())
                    && "IN".equals(t.direction()) && asOf.toLocalDate().equals(t.transDate()))
                    .findFirst().orElseThrow();
            // 원천 시연 설정·분류를 변경하지 않는다. 이 테스트는 누락된 온보딩을 0원으로 해석하지 않는다.
            var cashflow=cashflowProjection.project(scope,data,salary.id(),salary.amount(),refs,
                    new V5CashflowProjection.VerifiedInputs(next,asOf.toLocalDate(),List.of(),Map.of(),Set.of(),Set.of(),
                            false,false,Optional.empty()));
            var result=debtProjection.project(scope,data,refs,next,cashflow);
            assertEquals(DebtRepaymentCalculator.Lookup.AVAILABLE,result.lookup());
            assertNull(result.optionalBudgetCap(),persona+" 설정 미확정");
            assertEquals(1,result.obligations().size(),persona);
            var obligation=result.obligations().getFirst();
            var flow=data.plannedCashflows().stream().filter(f->f.loanScheduleId()!=null && "SCHEDULED".equals(f.status()))
                    .findFirst().orElseThrow();
            assertEquals(flow.amount(),((Number)obligation.get("required_krw")).longValue());
            assertEquals("estimated",obligation.get("certainty"));
            assertEquals(flow.amount(),result.mandatoryNewKrw());
            assertFalse(schema.writeJson(result.debt()).contains(persona+"-"));
            long other=users.findByLoginId("P01".equals(persona)?"P03":"P01").orElseThrow().getId();
            assertTrue(loans.findOwnedById(data.loans().getFirst().id(),other).isEmpty());
            if ("P01".equals(persona)) {
                var q=result.quotes().stream().filter(x->asOf.toLocalDate().equals(x.executionDate())).findFirst().orElseThrow();
                var assessment=new DebtRepaymentCalculator().assess(result.quotes(),q.loanRef(),q.executionDate(),
                        q.principal(),asOf,q.principal(),q.principal());
                assertEquals(((Number)l04.get("totalDebit")).longValue(),assessment.totalDebit());
                assertEquals(l04.get("feasible"),assessment.feasible());
            }
        }
    }

    @Test
    @DisplayName("P01/P04 적금 실제 원천·합성 확보금·우대 검산과 CALC 입력을 연결한다")
    void readsAndProjectsSavingInvestment() throws Exception {
        var at=OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
        var today=at.toLocalDate();
        var next=LocalDate.parse("2026-12-24");
        Map<String,Object> expected;
        try(var in=getClass().getResourceAsStream("/fixtures/verification/v1/expected-results.json")){
            expected=schema.readObject(new String(java.util.Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
        }
        var cases=(List<?>)expected.get("cases");
        java.util.function.Function<String,Map<?,?>> expectation=id->(Map<?,?>)cases.stream().map(x->(Map<?,?>)x)
                .filter(x->id.equals(x.get("id"))).findFirst().orElseThrow().get("expected");
        long expectedNew=((Number)expectation.apply("S03").get("newAllocation")).longValue();
        long expectedBonus=((Number)expectation.apply("S13").get("bonusDifference")).longValue();
        for(String persona:List.of("P01","P04")){
            long owner=users.findByLoginId(persona).orElseThrow().getId();
            var data=financialData.read(owner,at);
            var salary=data.bankTransactions().stream().filter(t->"SALARY".equals(t.category())
                    &&"CONFIRMED".equals(t.classificationStatus())&&"CONFIRMED".equals(t.dedupStatus())
                    &&"IN".equals(t.direction())&&today.equals(t.transDate())).findFirst().orElseThrow();
            var flow=data.plannedCashflows().stream().filter(f->f.savingsContractId()!=null&&"SCHEDULED".equals(f.status())).findFirst().orElseThrow();
            var run=UUID.randomUUID();
            var scope=new V5RequestAssembler.Scope(owner,run,1L,at);
            var refs=new V5References(owner,run,1L,at);
            var synthetic=Optional.of(new com.won.payday.ai.service.V5ReservationProjection.SyntheticScope(owner,persona+"-20261125",at));
            var funds=assembler.existingFunds(scope,data,salary.id(),refs,synthetic);
            assertFalse(funds.unresolved(),persona);
            var fund=funds.existingFunds().getFirst();
            long reserved=((Number)fund.get("remaining_krw")).longValue();
            var accountRef=refs.ref("bank",salary.accountId());
            var flowRef=refs.ref("flow",flow.id());
            long budget = salary.amount();
            // 실제 원천 그대로 #20을 통과시킨다. 아직 생활비 계좌와 조회 정규화 확인이 없어야 한다.
            var actualCashflow = cashflowProjection.project(scope, data, salary.id(), budget, refs,
                    new V5CashflowProjection.VerifiedInputs(next, today, List.of(), Map.of(), Set.of(), Set.of(),
                            false, false, synthetic));
            assertTrue(actualCashflow.calculation().unresolved(), persona);
            assertTrue(actualCashflow.calculation().unknownReasons().contains("생활비 계좌 미설정"), persona);
            var actualSaving = actualCashflow.optionalSavings().stream()
                    .filter(o -> flowRef.equals(o.get("obligation_ref"))).findFirst().orElseThrow();
            assertEquals(expectedNew, ((Number) actualSaving.get("new_required_krw")).longValue());
            assertEquals(reserved, ((Number) actualSaving.get("existing_funded_krw")).longValue());
            @SuppressWarnings("unchecked")
            var ev = (List<String>) actualSaving.get("evidence_ids");
            // 성공 조립 경로는 온보딩을 임의 완료하지 않는다. 실제 #20/#24의 의무·선택 적금·확보금은
            // 그대로 쓰고, 확정된 선택 예산과 일별 잔액만 테스트 전용 입력으로 대체한다.
            long mandatory = budget - expectedNew;
            var daily=today.datesUntil(next).map(day->new com.won.payday.ai.service.LivingCashflowCalculator.DailyBalance(accountRef,day,0L,ev)).toList();
            var baseline=new com.won.payday.ai.service.LivingCashflowCalculator.Scenario("baseline","conditional",0L,mandatory,
                    mandatory,0L,null,null,0L,daily,ev);
            var cashflow=new V5CashflowProjection.Projection(new com.won.payday.ai.service.LivingCashflowCalculator.Result(baseline,baseline,List.of()),
                    Map.of("allocation_budget_krw",budget),List.of(),actualCashflow.existingFunds(),
                    actualCashflow.obligations(),actualCashflow.optionalSavings(),List.of(),"cashflow-mean-max-v1");
            var context=new java.util.LinkedHashMap<String,Object>();
            context.put("run_id",run.toString());context.put("snapshot_id","snapshot-test");context.put("revision",1);
            context.put("data_version",1);context.put("contract_version","5.0.0-review");context.put("calculation_policy_version","saving-installment-v1");
            context.put("score_policy_version","PAYDAY_SCORE_20261201_REVIEW");context.put("currency","KRW");
            context.put("rate_unit","DECIMAL_RATIO");context.put("tax_basis","UNKNOWN");context.put("timezone","Asia/Seoul");
            context.put("next_payday",refs.day(next));context.put("comparison_end_day",refs.day(LocalDate.parse("2027-01-05")));
            var pending = savingAnalysis.prepare(scope, data, refs, context, actualCashflow, salary.id());
            assertTrue(pending.options().isEmpty(), "온보딩 미확정 상태의 선택 후보 금지");
            var pendingDebt = debtAnalysis.prepare(scope, data, refs, context, actualCashflow);
            var blockedBase = new V5RequestAssembler.Sections(List.of(), List.of(), List.of(), List.of(),
                    actualCashflow.forecastPolicyRef(), Map.of(), Map.of(), null, null, List.of());
            var blockedSections = savingAnalysis.combine(scope, refs,
                    debtAnalysis.combine(scope, refs, blockedBase, pendingDebt), pending);
            assertNull(blockedSections.serverFactPack(), "미확정 공통 자료를 확정하지 않는다");
            var result=savingAnalysis.prepare(scope,data,refs,context,cashflow,salary.id());
            var keep=result.options().stream().filter(o->flowRef.equals(o.get("obligation_ref"))).findFirst().orElseThrow();
            assertEquals(expectedNew,((Number)keep.get("new_allocation_krw")).longValue());
            assertEquals(flow.amount(),((Number)keep.get("execution_total_krw")).longValue());
            var effect=((List<?>)keep.get("effects")).stream().map(x->(Map<?,?>)x).filter(x->"BONUS_INTEREST".equals(x.get("metric"))).findFirst().orElseThrow();
            assertEquals(expectedBonus,((Number)effect.get("amount_krw")).longValue());
            assertEquals("CONDITIONAL",keep.get("validation_status"));
            assertEquals("PRE_TAX",effect.get("tax_basis"));
            if("P04".equals(persona))assertNull(result.currentAssetScore().get("score"));
            assertFalse(schema.writeJson(result.savingInvestment()).contains(persona+"-"));
            // #55와 #56을 공통 FACT_PACK에 함께 결합하고 실제 analyze 조립/형식/근거 검증까지 통과한다.
            var facts = new java.util.LinkedHashMap<String,Object>();
            facts.put("allocation_budget_krw", budget);
            facts.put("available_allocation_krw", budget);
            facts.put("baseline_cash_need_krw", mandatory);
            facts.put("mandatory_need_krw", mandatory);
            facts.put("shortfall_krw", 0L);
            facts.put("first_shortfall_day", null);
            facts.put("current_asset_score", result.currentAssetScore());
            var fact = new java.util.LinkedHashMap<String,Object>();
            fact.put("as_of", 0);
            fact.put("facts", facts);
            // 형식용 전망은 실제 #20의 원천 및 근거를 사용한다. 실제 고객의 확정 전망이라는 의미는 아니다.
            fact.put("forecasts", actualCashflow.forecasts());
            fact.put("global_constraints", List.of());
            fact.put("obligations", actualCashflow.obligations());
            fact.put("existing_funds", actualCashflow.existingFunds());
            fact.put("discretionary_krw", expectedNew);
            fact.put("options", List.of());
            fact.put("unknowns", List.of());
            fact.put("evidence_ids", refs.evidenceIds().stream().sorted().toList());
            var base = new V5RequestAssembler.Sections(List.of(), List.of(), List.of(), List.of(),
                    cashflow.forecastPolicyRef(), Map.of(), Map.of(), budget, fact, List.of());
            var debt = debtAnalysis.prepare(scope, data, refs, context, cashflow);
            var sections = savingAnalysis.combine(scope, refs, debtAnalysis.combine(scope, refs, base, debt), result);
            assertNotNull(sections.serverFactPack(), persona);
            var combined = sections.serverFactPack();
            var calculation=savingAnalysis.calculate(scope,data,refs,result,sections,"req-saving",
                    Map.of("operation","SAVING_EFFECT","inputs",Map.of("target_ref",keep.get("target_ref"),"amount_krw",expectedNew,
                            "execution_day",keep.get("execution_day"),"comparison_end_day",context.get("comparison_end_day")),
                            "evidence_ids",keep.get("evidence_ids")));
            assertEquals("CONDITIONAL",calculation.get("status"));
            var rejected=savingAnalysis.calculate(scope,data,refs,result,sections,"req-reject",
                    Map.of("operation","SAVING_CAPACITY","inputs",Map.of("target_ref","foreign-ref","execution_day",0),
                            "evidence_ids",keep.get("evidence_ids")));
            assertEquals("REJECTED",rejected.get("status"));
            var obligations = ((List<?>) combined.get("obligations")).stream().map(o -> (Map<?,?>) o).toList();
            assertEquals(obligations.size(), obligations.stream().map(o -> o.get("obligation_ref")).distinct().count());
            assertTrue(obligations.stream().noneMatch(o -> flowRef.equals(o.get("obligation_ref"))),
                    "선택 적금이 필수 의무로 중복 반영되면 안 된다");
            var combinedOptions = ((List<?>) combined.get("options")).stream().map(o -> (Map<?,?>) o).toList();
            var savingOptions = combinedOptions.stream().filter(o -> flowRef.equals(o.get("obligation_ref"))).toList();
            assertEquals(1, savingOptions.size(), "동일 적금 유지 후보는 한 번만 전달");
            var combinedKeep = savingOptions.getFirst();
            var funding = ((List<?>) combinedKeep.get("existing_funding")).stream().map(o -> (Map<?,?>) o).toList();
            assertEquals(1, funding.size());
            assertEquals(fund.get("earmark_ref"), funding.getFirst().get("earmark_ref"));
            assertEquals(reserved, ((Number) funding.getFirst().get("amount_krw")).longValue());
            assertEquals(expectedNew, ((Number) combined.get("discretionary_krw")).longValue());
            assertEquals(mandatory, ((Number) ((Map<?,?>) combined.get("facts")).get("mandatory_need_krw")).longValue());
            var request = assembler.analyze(scope,data,salary.id(),budget,context,refs,sections,List.of(),synthetic);
            var validated = wireGuard.validateFactPack(Map.of("type","FACT_PACK","payload",combined),
                    combined, request.evidenceIds());
            assertEquals(schema.readObject(schema.writeJson(combined)), validated);
            // C13: 공통 유지 옵션의 조건부 우대 차액은 독립 검산 S13과 같고,
            // 동일 조건을 적용하는 두 결과(선계산/재개 CALC)의 공통 부분 차이는 0이다.
            // 후보 전체 순효과/순위 비교는 #21/#58에서 별도로 검증한다.
            var calcPayload = Map.<String,Object>of("operation","SAVING_EFFECT","inputs",
                    Map.of("target_ref",keep.get("target_ref"),"amount_krw",expectedNew,
                            "execution_day",keep.get("execution_day"),"comparison_end_day",context.get("comparison_end_day")),
                    "evidence_ids",keep.get("evidence_ids"));
            // 최종 선택 예산이 선계산의 예산보다 작으면 유지 후보·선계산·CALC 모두 차단한다.
            // 원천과 독립 기대값은 수정하지 않는다. 테스트 전용 예산만 1원 낮춘다.
            var narrowFact = new java.util.LinkedHashMap<>(fact);
            narrowFact.put("discretionary_krw",expectedNew-1);
            var narrowBase = new V5RequestAssembler.Sections(List.of(),List.of(),List.of(),List.of(),
                    cashflow.forecastPolicyRef(),Map.of(),Map.of(),budget,narrowFact,List.of());
            var narrowSections = savingAnalysis.combine(scope,refs,debtAnalysis.combine(scope,refs,narrowBase,debt),result);
            assertNotNull(narrowSections.serverFactPack());
            var narrowOptions = ((List<?>)narrowSections.serverFactPack().get("options")).stream().map(o->(Map<?,?>)o).toList();
            assertTrue(narrowOptions.stream().noneMatch(o->keep.get("option_id").equals(o.get("option_id"))));
            assertTrue(narrowSections.calculationResults().stream().noneMatch(r->r.get("option") instanceof Map<?,?> o
                    &&keep.get("option_id").equals(o.get("option_id"))));
            var narrowCalc = savingAnalysis.calculate(scope,data,refs,result,narrowSections,"req-budget-excluded",calcPayload);
            assertEquals("REJECTED",narrowCalc.get("status"));
            assertEquals(List.of(),narrowCalc.get("effects"));
            // 미확정 FACT_PACK에서도 후보가 우회 노출되거나 CALC로 부활하지 않아야 한다.
            var noFactSections = savingAnalysis.combine(scope,refs,blockedBase,result);
            assertNull(noFactSections.serverFactPack());
            assertTrue(noFactSections.calculationResults().stream().noneMatch(r->r.get("option")!=null));
            var noFactCalc = savingAnalysis.calculate(scope,data,refs,result,noFactSections,"req-no-fact",calcPayload);
            assertEquals("REJECTED",noFactCalc.get("status"));

            var calcResponse = Map.<String,Object>of("type","CALC","payload",calcPayload);
            var calcScope = new V5Continuation.CalcScope(Map.of("SAVING_EFFECT",Set.of((String) keep.get("target_ref"))),
                    Set.of(), refs.day(LocalDate.parse("2027-01-05")), refs.day(next)-1, Set.of(accountRef));
            var step = continuation.handleCalculation(request,
                    new V5ModelGateway.WireResult("req-integration","common","analyze",calcResponse),
                    context,calcScope,sections.calculationResults(),Set.of(),1,
                    () -> savingAnalysis.calculate(scope,data,refs,result,sections,"req-integration",calcPayload));
            assertEquals(V5Continuation.CalculationAction.RESUME,step.action());
            assertEquals("CONDITIONAL",step.calculation().get("status"));
            var benefits = ((List<?>) combinedKeep.get("effects")).stream().map(o -> (Map<?,?>) o)
                    .filter(o -> "BONUS_INTEREST".equals(o.get("metric"))).toList();
            assertEquals(1, benefits.size());
            var repeatedBenefits = ((List<?>) step.calculation().get("effects")).stream().map(o -> (Map<?,?>) o)
                    .filter(o -> "BONUS_INTEREST".equals(o.get("metric"))).toList();
            assertEquals(1, repeatedBenefits.size());
            long firstBonus = ((Number) benefits.getFirst().get("amount_krw")).longValue();
            long secondBonus = ((Number) repeatedBenefits.getFirst().get("amount_krw")).longValue();
            assertEquals(expectedBonus, firstBonus);
            assertEquals(expectedBonus, secondBonus);
            assertEquals(((Number) expectation.apply("C13").get("candidateDifferenceContribution")).longValue(),
                    secondBonus - firstBonus);
            assertEquals("PRE_TAX", repeatedBenefits.getFirst().get("tax_basis"));
            var repeat = continuation.handleCalculation(request,
                    new V5ModelGateway.WireResult("req-repeat","common","analyze",calcResponse),
                    context,calcScope,step.calculations(),step.seenSignatures(),step.remainingCorrections(),
                    () -> { throw new AssertionError("동일 계산 재호출 금지"); });
            assertEquals(V5Continuation.CalculationAction.BLOCKED,repeat.action());
            assertEquals("REJECTED",repeat.calculation().get("status"));
            // I03: 정책 대조는 fixture 자체가 아니라 실제 개별 매수 요청 차단 결과로 검사한다.
            var individualPurchase = savingAnalysis.calculate(scope,data,refs,result,sections,"req-purchase",
                    Map.of("operation","ASSET_SCORE","inputs",Map.of("items",List.of(
                            Map.of("category","BUY","amount_krw",expectedNew,"account_ref",accountRef,
                                    "execution_day",0,"evidence_ids",keep.get("evidence_ids")))),
                            "evidence_ids",keep.get("evidence_ids")));
            boolean purchaseBlocked = "REJECTED".equals(individualPurchase.get("status"))
                    && individualPurchase.get("option")==null
                    && combinedOptions.stream().allMatch(o -> Set.of("SAVING_DEPOSIT","SECURITIES_DEPOSIT","EXTRA_REPAYMENT")
                            .contains(o.get("purpose")));
            assertEquals(expectation.apply("I03").get("noIndividualPurchase"),purchaseBlocked);
            assertNull(result.savingInvestment().get("securities_orders"));
            var rawRefs=new V5References(owner,run,1L,at);
            var raw=assembler.existingFunds(scope,data,salary.id(),rawRefs,Optional.empty());
            assertTrue(raw.unresolved(),persona);
            assertNull(raw.existingFunds().getFirst().get("remaining_krw"));
            var unresolved=new com.won.payday.ai.service.LivingCashflowCalculator.Scenario("baseline","unknown",null,null,null,null,null,null,null,List.of(),List.of());
            var blocked=new V5CashflowProjection.Projection(new com.won.payday.ai.service.LivingCashflowCalculator.Result(unresolved,unresolved,List.of("테스트 미확인 확보금")),
                    Map.of("allocation_budget_krw",budget),List.of(),raw.existingFunds(),List.of(),List.of(),List.of(),"cashflow-mean-max-v1");
            var noOption=savingAnalysis.prepare(scope,data,rawRefs,context,blocked,salary.id());
            assertTrue(noOption.options().isEmpty());
        }
    }
}
