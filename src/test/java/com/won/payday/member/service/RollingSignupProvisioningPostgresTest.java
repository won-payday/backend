package com.won.payday.member.service;

import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.SignupInput;
import com.won.payday.mydata.service.MockMydataPolicy;
import com.won.payday.mydata.service.MockSourceReplay;
import com.won.payday.support.ReviewDatabase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** 격리 CI에서만 실행. 두 날짜의 마스터를 사전 적재한 실제 PostgreSQL에서 검토 자료 복제를 확인한다. */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never",
        "spring.ai.model.chat=none", "app.signup.enabled=false", "app.signup.max-accounts=20",
        "app.mydata.mock.enabled=true", "app.mydata.mock.terms-version=rolling-review",
        "app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named = "PAYDAY_ROLLING_SIGNUP_INTEGRATION_TEST", matches = "true")
@Transactional
class RollingSignupProvisioningPostgresTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSourceReplay replay;
    @Autowired MockMydataPolicy policy;
    @Autowired PasswordVerifier passwords;

    @DynamicPropertySource
    static void isolatedDb(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", ReviewDatabase::url);
        registry.add("spring.datasource.username", () -> System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"));
        registry.add("spring.datasource.password", () -> System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD"));
        String secret = UUID.randomUUID().toString() + UUID.randomUUID();
        registry.add("app.jwt.secret", () -> secret);
    }

    private SignupCatalog.Catalog catalog(String variable) throws Exception {
        try (var in = Files.newInputStream(Path.of(System.getenv(variable)))) {
            return JsonMapper.builder().build().readValue(in, SignupCatalog.Catalog.class);
        }
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private List<Map<String, Object>> existingTerms() {
        return jdbc.queryForList("SELECT * FROM product_terms WHERE terms_version NOT LIKE '%-ROLLING-V1-%' ORDER BY id");
    }

    private List<Map<String, Object>> existingBenefits() {
        return jdbc.queryForList("""
                SELECT b.* FROM savings_benefit b JOIN product_terms t ON t.id=b.terms_id
                WHERE t.terms_version NOT LIKE '%-ROLLING-V1-%' ORDER BY b.id
                """);
    }

    private List<Map<String, Object>> existingBalances() {
        return jdbc.queryForList("SELECT id,balance FROM bank_account WHERE source_account_key !~ '^SG[0-9]+-' ORDER BY id");
    }

    // 테스트 트랜잭션 안에서만 DB 시계 조회를 재현한다. 서비스의 실제 시계/만료 정책은 바꾸지 않는다.
    private long create(SignupCatalog.Catalog catalog, String persona, String id, String raw, String hash) {
        var now = OffsetDateTime.parse(catalog.sourceAsOf()).plusHours(1);
        var provisioner = new SignupProvisioner(jdbc, replay, policy) {
            @Override OffsetDateTime databaseNow() { return now; }
        };
        return provisioner.create(new SignupInput(id, raw, "체험"), hash, catalog, persona, 20).owner();
    }

    private long verifyCustomer(long owner, String persona, SignupCatalog.Catalog catalog) {
        String suffix = "%-ROLLING-V1-" + catalog.date().replace("-", "");
        assertEquals(0L, count("""
                SELECT count(*) FROM savings_contract s JOIN product_terms t ON t.id=s.applied_terms_id
                WHERE s.user_id=? AND (t.terms_version NOT LIKE ? OR t.effective_from>s.subscribed_at
                   OR t.verification_status<>'UNKNOWN' OR t.source_url IS NOT NULL)
                """, owner, suffix));
        assertEquals(0L, count("""
                SELECT count(*) FROM loan l JOIN product_terms t ON t.id=l.applied_terms_id
                WHERE l.user_id=? AND (t.terms_version NOT LIKE ? OR t.effective_from>l.original_loan_date
                   OR t.verification_status<>'UNKNOWN' OR t.source_url IS NOT NULL)
                """, owner, suffix));
        assertEquals(0L, count("""
                SELECT count(*) FROM savings_benefit_progress p
                JOIN savings_contract s ON s.id=p.contract_id JOIN savings_benefit b ON b.id=p.benefit_id
                WHERE s.user_id=? AND (s.applied_terms_id<>p.terms_id OR b.terms_id<>p.terms_id)
                """, owner));
        if (Set.of("P01","P04").contains(persona)) {
            assertEquals(1L, count("""
                    SELECT count(*) FROM savings_contract s
                    JOIN savings_benefit b ON b.terms_id=s.applied_terms_id
                    JOIN savings_benefit_progress p ON p.contract_id=s.id AND p.benefit_id=b.id
                    WHERE s.user_id=? AND b.condition_code='AUTO_TRANSFER_11'
                      AND b.minimum_eligible_amount=300000 AND b.verification_status='UNKNOWN'
                      AND p.recognized_count=10 AND p.status='CONDITIONAL'
                    """, owner));
        }
        if ("P01".equals(persona)) {
            assertEquals(1L, count("""
                    SELECT count(*) FROM loan l JOIN product_terms t ON t.id=l.applied_terms_id
                    WHERE l.user_id=? AND t.rules_json->>'annual_exemption_reset'=l.next_exemption_date::text
                      AND t.effective_from=l.original_loan_date
                      AND t.rules_json->>'source'='MOCK_CONTRACT'
                    """, owner));
            return count("SELECT applied_terms_id FROM loan WHERE user_id=?", owner);
        }
        return 0L;
    }

    @Test
    @DisplayName("두 날짜의 5종 고객은 해당 날짜 약정을 참조하고 같은 날짜는 재사용하며 기존 고객·약정 불변")
    void versionedMastersIsolateDatesAndReuseWithinDate() throws Exception {
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        assertEquals(5L, count("SELECT count(*) FROM users"));
        var first = catalog("PAYDAY_ROLLING_CATALOG_FIRST");
        var second = catalog("PAYDAY_ROLLING_CATALOG_SECOND");
        assertFalse(first.approved());
        assertFalse(second.approved());
        assertNotEquals(first.date(), second.date());
        assertEquals(8L, count("SELECT count(*) FROM product_terms WHERE terms_version LIKE '%-ROLLING-V1-%'"));
        assertEquals(8L, count("""
                SELECT count(*) FROM savings_benefit b JOIN product_terms t ON t.id=b.terms_id
                WHERE t.terms_version LIKE '%-ROLLING-V1-%'
                """));
        var originalTerms = existingTerms();
        var originalBenefits = existingBenefits();
        var originalBalances = existingBalances();
        var masterBefore = jdbc.queryForList("SELECT * FROM product_terms ORDER BY id");
        var benefitsBefore = jdbc.queryForList("SELECT * FROM savings_benefit ORDER BY id");
        String raw = "synthetic-" + UUID.randomUUID();
        String hash = passwords.encodeForSignup(raw);
        long firstLoan = 0L, secondLoan = 0L;
        long[] balances = {3450000L, 7500000L, 2900000L, 6300000L, 8800000L};
        int next = 1;
        for (var c : List.of(first, second)) {
            for (int i = 0; i < SignupCatalog.PERSONAS.size(); i++) {
                String persona = SignupCatalog.PERSONAS.get(i);
                long owner = create(c, persona, "RGTEST" + next++, raw, hash);
                assertEquals(balances[i], count("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",
                        owner, "SG" + owner + "-" + persona + "-B001"));
                long loan = verifyCustomer(owner, persona, c);
                if (i == 0 && c == first) firstLoan = loan;
                if (i == 0 && c == second) secondLoan = loan;
            }
        }
        assertTrue(firstLoan > 0 && secondLoan > 0);
        assertNotEquals(firstLoan, secondLoan);
        long again = create(first, "P01", "RGTEST" + next, raw, hash);
        assertEquals(firstLoan, verifyCustomer(again, "P01", first));
        assertEquals(originalTerms, existingTerms());
        assertEquals(originalBenefits, existingBenefits());
        assertEquals(originalBalances, existingBalances());
        assertEquals(masterBefore, jdbc.queryForList("SELECT * FROM product_terms ORDER BY id"));
        assertEquals(benefitsBefore, jdbc.queryForList("SELECT * FROM savings_benefit ORDER BY id"));
        assertEquals(16L, count("SELECT count(*) FROM users"));
    }
}
