package com.won.payday.global.domain;

import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.ai.service.FinancialDataQueryService;
import com.won.payday.ai.service.V5CashflowProjection;
import com.won.payday.ai.service.V5DebtProjection;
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
            var ev=refs.evidence(flowRef,"MOCK_BANK",refs.day(flow.expectedProcessingDate()),"conditional","테스트용 예정 적금 유지");
            // #20의 완전한 온보딩/현금흐름 검산은 별도 테스트에서 검증한다.
            // 여기서는 실제 DB 원천 및 #24의 승인된 합성 재원과 독립 S03/S13을 연결하기 위해
            // 알려진 선택 예산과 일별 잔액의 테스트 전용 projection을 구성한다. DB 데이터는 변경하지 않는다.
            long budget=salary.amount(), mandatory=budget-expectedNew;
            var daily=today.datesUntil(next).map(day->new com.won.payday.ai.service.LivingCashflowCalculator.DailyBalance(accountRef,day,0L,ev)).toList();
            var baseline=new com.won.payday.ai.service.LivingCashflowCalculator.Scenario("baseline","conditional",0L,mandatory,
                    mandatory,0L,null,null,0L,daily,ev);
            var cashflow=new V5CashflowProjection.Projection(new com.won.payday.ai.service.LivingCashflowCalculator.Result(baseline,baseline,List.of()),
                    Map.of("allocation_budget_krw",budget),List.of(),funds.existingFunds(),List.of(),
                    List.of(Map.of("obligation_ref",flowRef,"target_ref",refs.ref("saving",flow.savingsContractId()),
                            "account_ref",accountRef,"required_krw",flow.amount(),"paid_krw",0L,"existing_funded_krw",reserved,
                            "new_required_krw",expectedNew,"certainty","conditional","evidence_ids",ev)),List.of(),"cashflow-mean-max-v1");
            var context=new java.util.LinkedHashMap<String,Object>();
            context.put("run_id",run.toString());context.put("snapshot_id","snapshot-test");context.put("revision",1);
            context.put("data_version",1);context.put("contract_version","5.0.0-review");context.put("calculation_policy_version","saving-installment-v1");
            context.put("score_policy_version","PAYDAY_SCORE_20261201_REVIEW");context.put("currency","KRW");
            context.put("rate_unit","DECIMAL_RATIO");context.put("tax_basis","UNKNOWN");context.put("timezone","Asia/Seoul");
            context.put("next_payday",refs.day(next));context.put("comparison_end_day",refs.day(LocalDate.parse("2027-01-05")));
            var result=savingAnalysis.prepare(scope,data,refs,context,cashflow,salary.id());
            var keep=result.options().stream().filter(o->flowRef.equals(o.get("obligation_ref"))).findFirst().orElseThrow();
            assertEquals(expectedNew,((Number)keep.get("new_allocation_krw")).longValue());
            assertEquals(flow.amount(),((Number)keep.get("execution_total_krw")).longValue());
            var effect=((List<?>)keep.get("effects")).stream().map(x->(Map<?,?>)x).filter(x->"BONUS_INTEREST".equals(x.get("metric"))).findFirst().orElseThrow();
            assertEquals(expectedBonus,((Number)effect.get("amount_krw")).longValue());
            assertEquals("CONDITIONAL",keep.get("validation_status"));
            assertEquals("PRE_TAX",effect.get("tax_basis"));
            var calculation=savingAnalysis.calculate(scope,data,refs,result,"req-saving",
                    Map.of("operation","SAVING_EFFECT","inputs",Map.of("target_ref",keep.get("target_ref"),"amount_krw",expectedNew,
                            "execution_day",keep.get("execution_day"),"comparison_end_day",context.get("comparison_end_day")),
                            "evidence_ids",keep.get("evidence_ids")));
            assertEquals("CONDITIONAL",calculation.get("status"));
            var rejected=savingAnalysis.calculate(scope,data,refs,result,"req-reject",
                    Map.of("operation","SAVING_CAPACITY","inputs",Map.of("target_ref","foreign-ref","execution_day",0),
                            "evidence_ids",keep.get("evidence_ids")));
            assertEquals("REJECTED",rejected.get("status"));
            if("P04".equals(persona))assertNull(result.currentAssetScore().get("score"));
            assertFalse(schema.writeJson(result.savingInvestment()).contains(persona+"-"));
            var sections=new V5RequestAssembler.Sections(List.of(),List.of(),List.of(),List.of(),"cashflow-mean-max-v1",
                    Map.of("contracts",List.of(),"quotes",List.of(),"completed_repayments",List.of()),
                    result.savingInvestment(),null,null,result.calculationResults());
            assembler.analyze(scope,data,salary.id(),budget,context,refs,sections,List.of(),synthetic);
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
