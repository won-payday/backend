package com.won.payday.global.domain;

import com.won.payday.member.repository.PaydayUserRepository;
import java.util.List;
import com.won.payday.account.repository.SavingsDepositRepository;
import com.won.payday.allocation.repository.FundReservationRepository;
import com.won.payday.mydata.repository.FinanceConnectionRepository;
import com.won.payday.mydata.repository.FinanceSyncRepository;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.product.repository.ProductScoreEvidenceRepository;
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
    "spring.jpa.hibernate.ddl-auto=update",
    "spring.jpa.properties.hibernate.hbm2ddl.halt_on_error=true",
    "spring.sql.init.mode=never",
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
    @Autowired SavingsDepositRepository deposits;
    @Autowired FundReservationRepository reservations;
    @Autowired FinanceConnectionRepository connections;
    @Autowired FinanceSyncRepository syncs;
    @Autowired PaydaySettingRepository settings;
    @Autowired ProductScoreEvidenceRepository scoreEvidence;

    @Test
    @DisplayName("Hibernate 재기동 후 v2.1 Seed의 39개 테이블 및 총 515행 검증")
    void seededTableCounts() {
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        assertEquals(39L, jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'", Long.class));
        assertEquals(5L, jdbc.queryForObject("SELECT COUNT(*) FROM public.users", Long.class), "users");
        assertEquals(6L, jdbc.queryForObject("SELECT COUNT(*) FROM public.bank_account", Long.class), "bank_account");
        assertEquals(5L, jdbc.queryForObject("SELECT COUNT(*) FROM public.payday_setting", Long.class), "payday_setting");
        assertEquals(78L, jdbc.queryForObject("SELECT COUNT(*) FROM public.finance_sync", Long.class), "finance_sync");
        assertEquals(106L, jdbc.queryForObject("SELECT COUNT(*) FROM public.bank_transaction", Long.class), "bank_transaction");
        assertEquals(15L, jdbc.queryForObject("SELECT COUNT(*) FROM public.expense_schedule", Long.class), "expense_schedule");
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM public.auto_transfer", Long.class), "auto_transfer");
        assertEquals(5L, jdbc.queryForObject("SELECT COUNT(*) FROM public.financial_product", Long.class), "financial_product");
        assertEquals(8L, jdbc.queryForObject("SELECT COUNT(*) FROM public.product_code", Long.class), "product_code");
        assertEquals(9L, jdbc.queryForObject("SELECT COUNT(*) FROM public.product_terms", Long.class), "product_terms");
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM public.product_rate_option", Long.class), "product_rate_option");
        assertEquals(4L, jdbc.queryForObject("SELECT COUNT(*) FROM public.savings_contract", Long.class), "savings_contract");
        assertEquals(8L, jdbc.queryForObject("SELECT COUNT(*) FROM public.savings_benefit", Long.class), "savings_benefit");
        assertEquals(8L, jdbc.queryForObject("SELECT COUNT(*) FROM public.savings_benefit_progress", Long.class), "savings_benefit_progress");
        assertEquals(36L, jdbc.queryForObject("SELECT COUNT(*) FROM public.savings_deposit", Long.class), "savings_deposit");
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM public.loan", Long.class), "loan");
        assertEquals(8L, jdbc.queryForObject("SELECT COUNT(*) FROM public.loan_schedule", Long.class), "loan_schedule");
        assertEquals(6L, jdbc.queryForObject("SELECT COUNT(*) FROM public.loan_repayment", Long.class), "loan_repayment");
        assertEquals(3L, jdbc.queryForObject("SELECT COUNT(*) FROM public.loan_repayment_quote", Long.class), "loan_repayment_quote");
        assertEquals(5L, jdbc.queryForObject("SELECT COUNT(*) FROM public.card", Long.class), "card");
        assertEquals(16L, jdbc.queryForObject("SELECT COUNT(*) FROM public.card_bill", Long.class), "card_bill");
        assertEquals(64L, jdbc.queryForObject("SELECT COUNT(*) FROM public.card_usage", Long.class), "card_usage");
        assertEquals(48L, jdbc.queryForObject("SELECT COUNT(*) FROM public.card_bill_line", Long.class), "card_bill_line");
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM public.securities_account", Long.class), "securities_account");
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM public.securities_holding", Long.class), "securities_holding");
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM public.securities_transaction", Long.class), "securities_transaction");
        assertEquals(23L, jdbc.queryForObject("SELECT COUNT(*) FROM public.planned_cashflow", Long.class), "planned_cashflow");
        assertEquals(33L, jdbc.queryForObject("SELECT COUNT(*) FROM public.transaction_match", Long.class), "transaction_match");
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM public.allocation_plan", Long.class), "allocation_plan");
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM public.allocation_item", Long.class), "allocation_item");
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM public.allocation_execution", Long.class), "allocation_execution");
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM public.finance_connection", Long.class), "finance_connection");
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM public.payday_notification", Long.class), "payday_notification");
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM public.product_score_evidence", Long.class), "product_score_evidence");
        assertEquals(2L, jdbc.queryForObject("SELECT COUNT(*) FROM public.fund_reservation", Long.class), "fund_reservation");
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM public.allocation_item_funding", Long.class), "allocation_item_funding");
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM public.allocation_approval", Long.class), "allocation_approval");
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM public.analysis_session", Long.class), "analysis_session");
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM public.execution_check", Long.class), "execution_check");
    }

    @Test
    @DisplayName("대표 고객의 금융정보를 조회하고 다른 고객의 ID 조회를 차단한다")
    void readByOwner() {
        Long p01 = users.findByLoginId("P01").orElseThrow().getId();
        Long p02 = users.findByLoginId("P02").orElseThrow().getId();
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
    @DisplayName("다섯 고객의 미확인 설정과 적금 납입 조회 근거를 Repository에서 확인한다")
    void readsV21FinancialRows() {
        for (String persona : List.of("P01", "P02", "P03", "P04", "P05")) {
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
        assertEquals(36L, deposits.count());
    }

    @Test
    @DisplayName("기존 확보금 및 위험등급 점수 근거의 소유권과 원본 상태를 보존한다")
    void readsExistingFundsAndScoreEvidence() {
        long p01 = users.findByLoginId("P01").orElseThrow().getId();
        long p04 = users.findByLoginId("P04").orElseThrow().getId();
        for (long user : List.of(p01, p04)) {
            var funds = reservations.findAllOwnedByUserId(user);
            assertEquals(1, funds.size());
            assertEquals(250000L, funds.getFirst().getRemainingAmount());
            assertEquals("UNKNOWN", funds.getFirst().getSourceType().name());
            long other = user == p01 ? p04 : p01;
            assertTrue(reservations.findOwnedById(funds.getFirst().getId(), other).isEmpty());
        }
        assertEquals(2L, scoreEvidence.count());
        for (var holding : holdings.findAllOwnedByUserId(p01)) {
            var evidence = scoreEvidence.findById(holding.getScoreEvidenceId()).orElseThrow();
            assertEquals(holding.getProductId(), evidence.getProductId());
            assertEquals(holding.getRiskGrade(), evidence.getOfficialRiskGrade());
            assertEquals(7 - evidence.getOfficialRiskGrade(), evidence.getInternalScore().intValue());
        }
        assertTrue(connections.findAllOwnedByUserId(p04).stream().anyMatch(c -> "NOT_CONNECTED".equals(c.getStatus().name())));
    }
}
