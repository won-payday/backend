package com.won.payday.transaction.classify;

import static org.junit.jupiter.api.Assertions.*;

import com.won.payday.support.ReviewDatabase;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import jakarta.persistence.EntityManager;

/**
 * 격리 검증 DB(payday_seed_review)의 P01~P05 seed 분류를 자동 분류 결과와 비교한다.
 * seed 거래를 UNKNOWN/UNKNOWN/SOURCE로 되돌리고 seed 연결(transaction_match)을 비운 뒤 자동 분류를 돌려
 * 원래 seed 분류와 맞추어 본다. 모든 변경은 테스트 트랜잭션으로 되돌린다.
 * 실행: PAYDAY_DATED_HTTP_TEST=true, DEMO_DATE(승인된 시연일), PAYDAY_JPA_TEST_DB_URL/USERNAME/PASSWORD.
 */
@SpringBootTest(properties = {
    "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never", "spring.ai.model.chat=none",
    "payday.execution.recovery-delay=PT1H",
    "app.mydata.mock.enabled=true", "app.mydata.mock.terms-version=demo-v1",
    "app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named = "PAYDAY_DATED_HTTP_TEST", matches = "true")
@Transactional
class SeedClassificationComparisonPostgresTest {
    private static final Set<String> DATES = Set.of("2026-12-06", "2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10");
    private static final List<String> PERSONAS = List.of("P01", "P02", "P03", "P04", "P05");
    private static final Set<String> LINKED = Set.of("TRANSFER_DUPLICATE", "FIXED_DEBT", "FIXED_SAVING");

    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired TransactionAutoClassifier classifier;

    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry r) {
        String url = ReviewDatabase.url();
        String user = System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password = System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if (user == null || password == null) throw new IllegalStateException("review DB credentials required");
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String secret = Base64.getEncoder().encodeToString(key);
        r.add("spring.datasource.url", () -> url);
        r.add("spring.datasource.username", () -> user);
        r.add("spring.datasource.password", () -> password);
        r.add("app.jwt.secret", () -> secret);
    }

    /** 거래 한 건의 분류. kind는 B(은행)·C(카드). */
    record Row(String persona, String kind, long id, String category, String status) {
        String key() { return kind + id; }
    }

    /** 페르소나별 seed 분류와 자동 분류 결과. */
    record Pair(Row seed, Row auto) {}

    @Test
    @DisplayName("P01~P05 급여 입금은 자동 분류(후보 포함)가 seed의 SALARY와 모두 일치한다")
    void salaryMatchesSeedForAllPersonas() {
        var pairs = compare();
        long seedSalary = 0;
        List<String> misses = new ArrayList<>();
        for (var p : pairs) {
            if (!"SALARY".equals(p.seed().category())) continue;
            seedSalary++;
            // CANDIDATE는 고객이 확정할 것으로 보고 같은 분류로 비교한다.
            boolean ok = "SALARY".equals(p.auto().category())
                    && Set.of("CONFIRMED", "CANDIDATE").contains(p.auto().status());
            if (!ok) misses.add(describe(p));
        }
        for (String persona : PERSONAS) {
            assertTrue(pairs.stream().anyMatch(p -> p.seed().persona().equals(persona)
                    && "SALARY".equals(p.seed().category())), persona + " seed 급여 거래 없음");
        }
        assertTrue(seedSalary > 0);
        assertEquals(List.of(), misses, "급여 불일치");
    }

    @Test
    @DisplayName("이체 중복·고정 대출·고정 적금은 확정 연결로 seed와 같은 분류가 된다")
    void linkedCategoriesMatchSeed() {
        var pairs = compare();
        List<String> misses = new ArrayList<>();
        long total = 0;
        for (var p : pairs) {
            if (!LINKED.contains(p.seed().category())) continue;
            total++;
            if (!p.seed().category().equals(p.auto().category()) || !"CONFIRMED".equals(p.auto().status()))
                misses.add(describe(p));
        }
        assertTrue(total > 0, "seed에 연결 분류 거래가 있어야 한다");
        assertEquals(List.of(), misses, "연결 분류 불일치");
    }

    @Test
    @DisplayName("그 밖의 분류는 일치율과 불일치 목록을 출력한다(실패 아님)")
    void reportOtherCategoryAgreement() {
        var pairs = compare();
        var perCategory = new LinkedHashMap<String, long[]>();
        List<String> diffs = new ArrayList<>();
        for (var p : pairs) {
            String c = p.seed().category();
            if ("SALARY".equals(c) || LINKED.contains(c)) continue;
            boolean same = c.equals(p.auto().category());
            long[] n = perCategory.computeIfAbsent(c, k -> new long[2]);
            n[1]++;
            if (same) n[0]++;
            else diffs.add(describe(p));
        }
        System.out.println("SEED_CLASSIFICATION_REPORT 카테고리별 일치율");
        perCategory.forEach((c, n) -> System.out.printf("  %s: %d/%d (%.1f%%)%n", c, n[0], n[1],
                n[1] == 0 ? 100.0 : 100.0 * n[0] / n[1]));
        System.out.println("SEED_CLASSIFICATION_REPORT 불일치 " + diffs.size() + "건");
        diffs.forEach(d -> System.out.println("  " + d));
    }

    private static String describe(Pair p) {
        return "%s %s seed=%s/%s auto=%s/%s".formatted(p.seed().persona(), p.seed().key(),
                p.seed().category(), p.seed().status(), p.auto().category(), p.auto().status());
    }

    /** seed 분류를 기록하고 초기화한 뒤 자동 분류를 돌려 (seed, 자동) 쌍을 돌려준다. */
    private List<Pair> compare() {
        String day = System.getenv("DEMO_DATE");
        if (day == null || !DATES.contains(day)) throw new IllegalStateException("approved review date required");
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        LocalDate today = LocalDate.parse(day);
        List<Pair> pairs = new ArrayList<>();
        for (String persona : PERSONAS) {
            long owner = jdbc.queryForObject("SELECT id FROM users WHERE login_id=?", Long.class, persona);
            var seed = snapshot(persona, owner);
            assertFalse(seed.isEmpty(), persona + " seed 거래 없음");
            reset(owner);
            em.flush();
            em.clear();
            classifier.run(owner, today);
            em.flush();
            em.clear();
            var auto = snapshot(persona, owner);
            for (var entry : seed.entrySet()) {
                Row after = auto.get(entry.getKey());
                assertNotNull(after, persona + " 자동 분류 뒤 거래 " + entry.getKey() + "가 사라졌다");
                pairs.add(new Pair(entry.getValue(), after));
            }
        }
        return pairs;
    }

    private Map<String, Row> snapshot(String persona, long owner) {
        var rows = new LinkedHashMap<String, Row>();
        jdbc.query("""
                SELECT 'B' AS kind, t.id, t.category, t.classification_status
                FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id WHERE a.user_id=?
                UNION ALL
                SELECT 'C', u.id, u.category, u.classification_status
                FROM card_usage u JOIN card c ON c.id=u.card_id WHERE c.user_id=?
                ORDER BY 1, 2
                """, rs -> {
            var row = new Row(persona, rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4));
            rows.put(row.key(), row);
        }, owner, owner);
        return rows;
    }

    /** 보호 규칙(CUSTOMER, SOURCE+CONFIRMED)을 피하도록 분류를 UNKNOWN/UNKNOWN/SOURCE로 되돌리고 seed 연결을 비운다. */
    // consumption_included도 NULL로 비우는 이유: 자동 분류가 확정 시에만 값을 채우므로 seed 값이 남아 결과를 가리지 않게 한다.
    private void reset(long owner) {
        jdbc.update("""
                DELETE FROM transaction_match WHERE bank_transaction_id IN
                (SELECT t.id FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id WHERE a.user_id=?)
                """, owner);
        jdbc.update("""
                UPDATE bank_transaction SET category='UNKNOWN', classification_status='UNKNOWN',
                classification_source='SOURCE', consumption_included=NULL
                WHERE account_id IN (SELECT id FROM bank_account WHERE user_id=?)
                """, owner);
        jdbc.update("""
                UPDATE card_usage SET category='UNKNOWN', classification_status='UNKNOWN',
                classification_source='SOURCE', consumption_included=NULL
                WHERE card_id IN (SELECT id FROM card WHERE user_id=?)
                """, owner);
    }
}
