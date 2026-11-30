package com.won.payday.global.domain;

import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.ai.dto.*;
import com.won.payday.ai.dto.InitialAnalysisContext.ReservationEvidence;
import com.won.payday.ai.dto.InitialAnalysisContext.TaxBasis;
import com.won.payday.ai.service.*;
import com.won.payday.global.exception.BusinessException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import com.won.payday.account.repository.BankAccountRepository;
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
    "spring.jpa.hibernate.ddl-auto=validate",
    "spring.sql.init.mode=never",
    "spring.datasource.hikari.read-only=true",
    "spring.ai.model.chat=none"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named = "PAYDAY_JPA_INTEGRATION_TEST", matches = "true")
@Transactional(readOnly = true)
class SeedJpaReadIntegrationTest {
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
    @Autowired BankTransactionRepository transactions;
    @Autowired LoanRepository loans;
    @Autowired LoanRepaymentQuoteRepository quotes;
    @Autowired SecuritiesHoldingRepository holdings;
    @Autowired ProductTermsRepository terms;
    @Autowired FinancialDataQueryService financialData;
    @Autowired SpecialistInputAssembler specialistInputs;
    @Autowired SupervisorInputAssembler supervisorInputs;
    @Autowired AiJsonSchemaValidator json;

    @Test
    @DisplayName("참고 DDL과 Seed의 28개 테이블 실제 행 수 검증")
    void seededTableCounts() {
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM public.auto_transfer", Long.class), "auto_transfer");
        assertEquals(6L, jdbc.queryForObject("SELECT COUNT(*) FROM public.bank_account", Long.class), "bank_account");
        assertEquals(106L, jdbc.queryForObject("SELECT COUNT(*) FROM public.bank_transaction", Long.class), "bank_transaction");
        assertEquals(5L, jdbc.queryForObject("SELECT COUNT(*) FROM public.card", Long.class), "card");
        assertEquals(16L, jdbc.queryForObject("SELECT COUNT(*) FROM public.card_bill", Long.class), "card_bill");
        assertEquals(48L, jdbc.queryForObject("SELECT COUNT(*) FROM public.card_bill_line", Long.class), "card_bill_line");
        assertEquals(64L, jdbc.queryForObject("SELECT COUNT(*) FROM public.card_usage", Long.class), "card_usage");
        assertEquals(15L, jdbc.queryForObject("SELECT COUNT(*) FROM public.expense_schedule", Long.class), "expense_schedule");
        assertEquals(75L, jdbc.queryForObject("SELECT COUNT(*) FROM public.finance_sync", Long.class), "finance_sync");
        assertEquals(5L, jdbc.queryForObject("SELECT COUNT(*) FROM public.financial_product", Long.class), "financial_product");
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM public.loan", Long.class), "loan");
        assertEquals(6L, jdbc.queryForObject("SELECT COUNT(*) FROM public.loan_repayment", Long.class), "loan_repayment");
        assertEquals(3L, jdbc.queryForObject("SELECT COUNT(*) FROM public.loan_repayment_quote", Long.class), "loan_repayment_quote");
        assertEquals(8L, jdbc.queryForObject("SELECT COUNT(*) FROM public.loan_schedule", Long.class), "loan_schedule");
        assertEquals(5L, jdbc.queryForObject("SELECT COUNT(*) FROM public.payday_setting", Long.class), "payday_setting");
        assertEquals(23L, jdbc.queryForObject("SELECT COUNT(*) FROM public.planned_cashflow", Long.class), "planned_cashflow");
        assertEquals(8L, jdbc.queryForObject("SELECT COUNT(*) FROM public.product_code", Long.class), "product_code");
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM public.product_rate_option", Long.class), "product_rate_option");
        assertEquals(9L, jdbc.queryForObject("SELECT COUNT(*) FROM public.product_terms", Long.class), "product_terms");
        assertEquals(8L, jdbc.queryForObject("SELECT COUNT(*) FROM public.savings_benefit", Long.class), "savings_benefit");
        assertEquals(8L, jdbc.queryForObject("SELECT COUNT(*) FROM public.savings_benefit_progress", Long.class), "savings_benefit_progress");
        assertEquals(4L, jdbc.queryForObject("SELECT COUNT(*) FROM public.savings_contract", Long.class), "savings_contract");
        assertEquals(36L, jdbc.queryForObject("SELECT COUNT(*) FROM public.savings_deposit", Long.class), "savings_deposit");
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM public.securities_account", Long.class), "securities_account");
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM public.securities_holding", Long.class), "securities_holding");
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM public.securities_transaction", Long.class), "securities_transaction");
        assertEquals(33L, jdbc.queryForObject("SELECT COUNT(*) FROM public.transaction_match", Long.class), "transaction_match");
        assertEquals(5L, jdbc.queryForObject("SELECT COUNT(*) FROM public.users", Long.class), "users");
    }

    @Test
    @DisplayName("대표 고객의 금융정보를 조회하고 다른 고객의 ID 조회를 차단한다")
    void readByOwner() {
        Long p01 = users.findByEmail("p01@example.invalid").orElseThrow().getId();
        Long p02 = users.findByEmail("p02@example.invalid").orElseThrow().getId();
        assertNotEquals(p01, p02);
        var owned = accounts.findAllOwnedByUserId(p01);
        assertEquals(2, owned.size());
        var salary = owned.stream().filter(a -> "P01-B001".equals(a.getSourceAccountKey())).findFirst().orElseThrow();
        assertEquals(3450000L, salary.getBalance());
        assertEquals(3450000L, salary.getWithdrawableAmount());
        assertTrue(accounts.findOwnedById(salary.getId(), p02).isEmpty());
        assertEquals(33, transactions.findAllOwnedByUserId(p01).size());
        assertTrue(loans.findAllOwnedByUserId(p02).isEmpty());
        assertEquals(1, loans.findAllOwnedByUserId(p01).size());
        assertEquals(3, quotes.findAllOwnedByUserId(p01).size());
        assertEquals(2, holdings.findAllOwnedByUserId(p01).size());
        assertTrue(quotes.findAllOwnedByUserId(p02).isEmpty());
        assertTrue(terms.findAll().stream().allMatch(t -> t.getRulesJson() != null
            && t.getRulesJson().stripLeading().startsWith("{")));
    }

    @Test
    @DisplayName("P01~P05의 실제 PostgreSQL 데이터를 읽어 세 역할의 입력 JSON을 생성한다")
    void assembleAllPersonas() throws Exception {
        var customerFixture = json.readObject(Files.readString(Path.of("docs/seed/v1/customer/customer_seed.json")));
        var debtFixture = json.readObject(Files.readString(Path.of("docs/seed/v1/customer/customer_debt_input.json")));
        for (Map<String, Object> profile : rows(customerFixture.get("profiles"))) {
            String persona = (String) profile.get("personaId");
            long user = userId(persona);
            var snapshot = financialData.read(user, OffsetDateTime.parse((String) profile.get("dataAsOf")));
            var context = context(profile, snapshot, debtFixture);
            var prepared = specialistInputs.prepare(snapshot, context);

            for (var input : List.of(prepared.cashflow(), prepared.debt(), prepared.savingInvestment())) {
                // 역할별 계약과 실제 JSON 왕복 검증. 금융 결과 정답 파일은 읽지 않는다.
                String wire = json.encode(input);
                var payload = json.readObject(wire);
                json.validate(input.schemaName(), payload);
                assertEquals(number(profile.get("salaryAmount")), number(payload.get("salaryAmount")), persona);
                assertEquals(profile.get("dataLookupStatus"), payload.get("dataLookupStatus"), persona);
                assertEquals(profile.get("nextPayday"), payload.get("nextPayday"), persona);
                assertFalse(wire.contains("@example.invalid"), persona);
                assertFalse(wire.contains("password_hash"), persona);
                assertFalse(wire.contains((String) profile.get("salaryTransactionId")), persona);
                assertFalse(wire.contains((String) profile.get("salaryAccountId")), persona);
                assertEquals(context.salaryTransactionId(),
                        prepared.references().get((String) payload.get("salaryTransactionId")).databaseId(), persona);
                assertEquals(rows(profile.get("existingReservations")).stream()
                                .mapToLong(r -> number(r.get("reservedAmount"))).sum(),
                        rows(payload.get("existingReservations")).stream()
                                .mapToLong(r -> number(r.get("reservedAmount"))).sum(), persona);
            }
            var cashflow = prepared.cashflow().payload();
            var debt = prepared.debt().payload();
            var saving = prepared.savingInvestment().payload();
            assertEquals(cashflow.get("snapshotId"), debt.get("snapshotId"), persona);
            assertEquals(cashflow.get("analysisId"), saving.get("analysisId"), persona);
            assertEquals(3, rows(cashflow.get("historyCycles")).size(), persona);
            if ("P01".equals(persona)) {
                var source = object(debtFixture.get("P01"));
                assertEquals(number(source.get("availableAllocationAmount")), number(debt.get("availableAllocationAmount")));
                assertEquals(rows(source.get("loans")).size(), rows(debt.get("loans")).size());
                assertEquals(rows(source.get("repaymentQuotes")).size(), rows(debt.get("repaymentQuotes")).size());
                assertEquals(number(rows(source.get("loans")).getFirst().get("remainingPrincipal")),
                        number(rows(debt.get("loans")).getFirst().get("remainingPrincipal")));
                assertEquals(2, rows(saving.get("securitiesHoldings")).size());
                assertTrue(rows(debt.get("loanSchedules")).stream().anyMatch(r -> r.get("principalDue") == null));
                assertTrue(rows(debt.get("repaymentQuotes")).stream().anyMatch(r -> "PARTIAL".equals(r.get("verificationStatus"))));
            }
            if ("P02".equals(persona) || "P04".equals(persona)) {
                assertTrue(rows(debt.get("loans")).isEmpty());
                assertFalse(prepared.loanAnalysisRequired());
            }
            if ("P05".equals(persona)) {
                assertTrue(rows(debt.get("loans")).isEmpty());
                assertTrue(prepared.loanAnalysisRequired());
            }
        }
    }

    @Test
    @DisplayName("타 고객 급여와 미확인 기존 확보금으로 AI 입력을 만들지 않는다")
    void rejectsUntrustedContext() throws Exception {
        var customer = json.readObject(Files.readString(Path.of("docs/seed/v1/customer/customer_seed.json")));
        var debt = json.readObject(Files.readString(Path.of("docs/seed/v1/customer/customer_debt_input.json")));
        var p01 = rows(customer.get("profiles")).getFirst();
        var p02 = rows(customer.get("profiles")).get(1);
        var snapshot = financialData.read(userId("P01"), OffsetDateTime.parse((String) p01.get("dataAsOf")));
        var ctx = context(p01, snapshot, debt);
        var other = salaryId(userId("P02"), (String) p02.get("salaryTransactionId"));
        assertThrows(BusinessException.class, () -> specialistInputs.prepare(snapshot,
                new InitialAnalysisContext(other, ctx.allocationBudget(), ctx.availableAllocationAmount(),
                        ctx.nextPayday(), ctx.comparisonEndDate(), ctx.taxBasis(), ctx.reservations())));
        assertThrows(BusinessException.class, () -> specialistInputs.prepare(snapshot,
                new InitialAnalysisContext(ctx.salaryTransactionId(), ctx.allocationBudget(), ctx.availableAllocationAmount(),
                        ctx.nextPayday(), ctx.comparisonEndDate(), ctx.taxBasis(), new ReservationEvidence(false, Map.of()))));
        var first = specialistInputs.prepare(snapshot, ctx);
        var second = specialistInputs.prepare(snapshot, ctx);
        assertNotEquals(first.cashflow().payload().get("salaryTransactionId"), second.cashflow().payload().get("salaryTransactionId"));
    }

    @Test
    @DisplayName("총괄 입력은 동일한 분석 기준의 전문 결과만 받고 만료 견적은 확정으로 넘기지 않는다")
    void supervisorAndQuoteExpiry() throws Exception {
        var customer = json.readObject(Files.readString(Path.of("docs/seed/v1/customer/customer_seed.json")));
        var debt = json.readObject(Files.readString(Path.of("docs/seed/v1/customer/customer_debt_input.json")));
        var p01 = rows(customer.get("profiles")).getFirst();
        var snapshot = financialData.read(userId("P01"), OffsetDateTime.parse("2026-12-01T12:00:00+09:00"));
        var prepared = specialistInputs.prepare(snapshot, context(p01, snapshot, debt));
        assertTrue(rows(prepared.debt().payload().get("repaymentQuotes")).stream()
                .allMatch(r -> "UNKNOWN".equals(r.get("verificationStatus"))));

        var cashflow = resultFixture("cashflow", prepared);
        var loan = resultFixture("debt", prepared);
        var saving = resultFixture("saving-investment", prepared);
        var dto = supervisorInputs.prepare(prepared, cashflow, loan, saving);
        assertEquals("supervisor-input", dto.schemaName());
        json.validate(dto.schemaName(), json.readObject(json.encode(dto)));
        loan.put("snapshotId", "WRONG-SNAPSHOT");
        assertThrows(BusinessException.class, () -> supervisorInputs.prepare(prepared, cashflow, loan, saving));
    }

    private Map<String, Object> resultFixture(String role, PreparedAnalysisInputs inputs) throws Exception {
        // 형식 검증용 보류 응답만 사용한다. 실제 LLM 응답이나 계산 결과가 아니다.
        try (var in = getClass().getResourceAsStream("/fixtures/ai/shape/" + role + "-output.json")) {
            assertNotNull(in);
            var output = json.readObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            for (String k : List.of("analysisId", "snapshotId", "requestRevision", "dataAsOf")) {
                output.put(k, inputs.supervisorBase().get(k));
            }
            return output;
        }
    }

    private long userId(String persona) {
        return users.findByEmail(persona.toLowerCase(Locale.ROOT) + "@example.invalid").orElseThrow().getId();
    }

    private long salaryId(long user, String sourceKey) {
        return transactions.findAllOwnedByUserId(user).stream()
                .filter(t -> sourceKey.equals(t.getSourceRowKey())).findFirst().orElseThrow().getId();
    }

    private InitialAnalysisContext context(Map<String, Object> profile, FinancialSnapshot snapshot,
            Map<String, Object> debtFixture) {
        String persona = (String) profile.get("personaId");
        var supplemental = new LinkedHashMap<Long, Long>();
        // 프로필에만 존재하는 기존 확보금의 확인된 합성 입력. 운영 코드는 이 파일을 읽지 않는다.
        for (var reservation : rows(profile.get("existingReservations"))) {
            long account = accounts.findAllOwnedByUserId(snapshot.userId()).stream()
                    .filter(x -> reservation.get("accountId").equals(x.getSourceAccountKey()))
                    .findFirst().orElseThrow().getId();
            var due = LocalDate.parse((String) reservation.get("scheduledDate"));
            var matched = snapshot.plannedCashflows().stream()
                    .filter(x -> Objects.equals(x.paymentAccountId(), account)
                            && "AUTO_TRANSFER".equals(x.sourceKind()) && due.equals(x.expectedProcessingDate())).toList();
            assertEquals(1, matched.size(), persona + " 확보금 지급 일정");
            supplemental.put(matched.getFirst().id(), number(reservation.get("reservedAmount")));
        }
        long budget = number(profile.get("salaryAmount"));
        // P01의 사전 입력 예시에서 가용액을 가져온다. 다른 고객은 형식 검증 전용 0원 입력이며 계산 정답이 아니다.
        long available = "P01".equals(persona) ? number(object(debtFixture.get("P01")).get("availableAllocationAmount")) : 0L;
        return new InitialAnalysisContext(salaryId(snapshot.userId(), (String) profile.get("salaryTransactionId")),
                budget, available, LocalDate.parse((String) profile.get("nextPayday")), LocalDate.parse("2027-01-05"),
                TaxBasis.PRE_TAX, new ReservationEvidence(true, supplemental));
    }

    private static long number(Object value) { return ((Number) value).longValue(); }
    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) { return (Map<String, Object>) value; }
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object value) { return (List<Map<String, Object>>) value; }
}

