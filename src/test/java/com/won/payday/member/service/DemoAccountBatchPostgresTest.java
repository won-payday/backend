package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.SignupInput;
import com.won.payday.mydata.repository.FinanceSyncRepository;
import com.won.payday.mydata.service.MockMydataPolicy;
import com.won.payday.mydata.service.MockSourceReplay;
import com.won.payday.support.ReviewDatabase;
import com.won.paydayops.DemoAccountCli;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** 기존 rolling CI의 격리 DB에서 실제 CLI JPA/JDBC 구성을 사용한다. */
@EnabledIfEnvironmentVariable(named = "PAYDAY_DEMO_ACCOUNT_BATCH_TEST", matches = "true")
class DemoAccountBatchPostgresTest {
    private static final List<String> PERSONAS = List.of("P01", "P01", "P01", "P01", "P01", "P01");

    @Test
    @DisplayName("여섯 계정 커밋, 동일 배치 중복 거절, 기존 계정 불변 및 마지막 실패 전체 롤백")
    void batchIsAtomicAndIndependent() {
        var source = new DriverManagerDataSource(ReviewDatabase.url(),
                System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"), System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD"));
        try (var context = DemoAccountCli.open(source)) {
            var jdbc = context.getBean(JdbcTemplate.class);
            var manager = context.getBean(JpaTransactionManager.class);
            var replay = new MockSourceReplay(context.getBean(FinanceSyncRepository.class), jdbc);
            var policy = new MockMydataPolicy(true, "demo-batch-review", 86400, jdbc);
            var passwords = new PasswordVerifier();
            var pack = new RollingSignupPack(true, context);
            assertTrue(pack.prepared());
            var day = LocalDate.parse("2026-12-08");
            var plan = new DemoAccountBatch.Plan("payday_seed_review", day, "TESTA", PERSONAS, 100);
            var provisioner = new SignupProvisioner(jdbc, replay, policy) {
                @Override OffsetDateTime databaseNow() { return day.atStartOfDay(SignupCatalog.KST).toOffsetDateTime(); }
            };
            var batch = new DemoAccountBatch(jdbc, provisioner, pack, passwords, manager);
            assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
            long usersBefore = count(jdbc, "SELECT count(*) FROM public.users");
            String originals = originalBalances(jdbc);
            assertEquals(6, batch.prepare(plan));
            assertEquals(usersBefore + 6, count(jdbc, "SELECT count(*) FROM public.users"));
            var owners = new ArrayList<Long>();
            for (int slot = 1; slot <= 6; slot++) {
                long owner = count(jdbc, "SELECT id FROM public.users WHERE login_id=?", plan.loginId(slot));
                owners.add(owner);
                assertEquals(3_450_000L, count(jdbc, "SELECT balance FROM public.bank_account WHERE user_id=? AND source_account_key=?",
                        owner, "SG" + owner + "-P01-B001"));
                assertTrue(PasswordVerifier.isActiveHash(jdbc.queryForObject(
                        "SELECT password_hash FROM public.users WHERE id=?", String.class, owner)));
                assertEquals(0L, count(jdbc, "SELECT count(*) FROM public.finance_connection WHERE user_id=?", owner));
                assertTrue(replay.snapshot(owner, provisioner.databaseNow()).values().stream().allMatch(MockSourceReplay.Proof::complete));
            }
            assertEquals(6, owners.stream().distinct().count());
            new TransactionTemplate(manager).executeWithoutResult(status -> {
                assertEquals(1, jdbc.update("UPDATE public.bank_account SET balance=balance-1 WHERE user_id=? AND source_account_key=?",
                        owners.getFirst(), "SG" + owners.getFirst() + "-P01-B001"));
                assertEquals(3_450_000L, count(jdbc, "SELECT balance FROM public.bank_account WHERE user_id=? AND source_account_key=?",
                        owners.get(1), "SG" + owners.get(1) + "-P01-B001"));
                status.setRollbackOnly();
            });
            assertEquals(ErrorCode.LOGIN_ID_UNAVAILABLE, assertThrows(BusinessException.class,
                    () -> batch.prepare(plan)).getErrorCode());
            long used = count(jdbc, "SELECT count(DISTINCT user_id) FROM public.bank_account WHERE source_account_key ~ '^SG[0-9]+-'");
            var limited = new DemoAccountBatch.Plan(plan.database(), day, "TESTB", PERSONAS, Math.toIntExact(used + 5));
            assertEquals(ErrorCode.SIGNUP_LIMIT_REACHED, assertThrows(BusinessException.class,
                    () -> batch.prepare(limited)).getErrorCode());
            assertEquals(usersBefore + 6, count(jdbc, "SELECT count(*) FROM public.users"));

            var failureDay = LocalDate.parse("2026-12-12");
            var failurePlan = new DemoAccountBatch.Plan(plan.database(), failureDay, "TESTC", PERSONAS, 100);
            long terms = count(jdbc, "SELECT count(*) FROM public.product_terms");
            long benefits = count(jdbc, "SELECT count(*) FROM public.savings_benefit");
            long accounts = count(jdbc, "SELECT count(*) FROM public.bank_account");
            long sync = count(jdbc, "SELECT count(*) FROM public.finance_sync");
            var failLast = new SignupProvisioner(jdbc, replay, policy) {
                private int calls;
                @Override OffsetDateTime databaseNow() { return failureDay.atStartOfDay(SignupCatalog.KST).toOffsetDateTime(); }
                @Override public Created createSelected(SignupInput input, String hash, SignupCatalog.Selection selection,
                                                       String persona, int limit) {
                    var created = super.createSelected(input, hash, selection, persona, limit);
                    if (++calls == 6) throw new IllegalStateException("synthetic final slot failure");
                    return created;
                }
            };
            assertThrows(IllegalStateException.class, () -> new DemoAccountBatch(jdbc, failLast, pack, passwords, manager).prepare(failurePlan));
            assertEquals(usersBefore + 6, count(jdbc, "SELECT count(*) FROM public.users"));
            assertEquals(terms, count(jdbc, "SELECT count(*) FROM public.product_terms"));
            assertEquals(benefits, count(jdbc, "SELECT count(*) FROM public.savings_benefit"));
            assertEquals(accounts, count(jdbc, "SELECT count(*) FROM public.bank_account"));
            assertEquals(sync, count(jdbc, "SELECT count(*) FROM public.finance_sync"));
            assertTrue(originals.equals(originalBalances(jdbc)));
        }
    }

    private static long count(JdbcTemplate jdbc, String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private static String originalBalances(JdbcTemplate jdbc) {
        return jdbc.queryForObject("""
                SELECT md5(coalesce(jsonb_agg(to_jsonb(a) ORDER BY a.id)::text,''))
                FROM public.bank_account a
                WHERE NOT EXISTS (SELECT 1 FROM public.users u WHERE u.id=a.user_id AND u.login_id ~ '^D194[A-Z0-9]{5}[1-6]$')
                """, String.class);
    }
}
