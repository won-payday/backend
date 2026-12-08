package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.SignupInput;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** #194 운영자 전용 일괄 생성. Spring 컴포넌트나 HTTP 진입점으로 등록하지 않는다. */
public final class DemoAccountBatch {
    public static final int SLOTS = 6;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final SignupProvisioner provisioner;
    private final RollingSignupPack pack;
    private final PasswordVerifier passwords;
    private final TransactionTemplate transaction;

    public DemoAccountBatch(JdbcTemplate jdbc, SignupProvisioner provisioner, RollingSignupPack pack,
                            PasswordVerifier passwords, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.provisioner = provisioner;
        this.pack = pack;
        this.passwords = passwords;
        this.transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    static boolean isReserved(String loginId) {
        return loginId.matches("D194[A-Z0-9]{5}[1-6]");
    }

    /** 1~4 심사위원, 5 발표자, 6 예비. 배치 키는 인증 자격이 아니다. */
    public record Plan(String database, LocalDate date, String batchKey, List<String> personas, int totalLimit) {
        public Plan {
            if (database == null || !database.matches("[a-z][a-z0-9_]{0,62}") || date == null
                    || batchKey == null || !batchKey.matches("[A-Z0-9]{5}")
                    || personas == null || personas.size() != SLOTS
                    || personas.stream().anyMatch(p -> p == null || !SignupCatalog.PERSONAS.contains(p))
                    || totalLimit < SLOTS) throw new IllegalArgumentException("시연 배치 설정 불일치");
            personas = List.copyOf(personas);
        }

        public String loginId(int slot) {
            if (slot < 1 || slot > SLOTS) throw new IllegalArgumentException("시연 슬롯 불일치");
            return "D194" + batchKey + slot;
        }

        @Override public String toString() { return "DemoAccountPlan[REDACTED]"; }
    }

    /**
     * 기존 가입과 동일한 잠금/정원 및 실제 승인 pack을 사용한다.
     * 중복은 성공으로 간주하지 않는다. 영속 provenance 없이 기존 계정을 재배정하지 않는다.
     */
    public int prepare(Plan plan) {
        return prepare(plan,null);
    }

    /** 승인된 입금 전 모드는 별도 선택, 기존 rolling 경로에는 영향 없음. */
    public int prepare(Plan plan,DemoPreCreditCatalog preCredit) {
        return transaction.execute(status -> {
            if (!plan.database().equals(jdbc.queryForObject("SELECT current_database()", String.class))
                    || !Integer.valueOf(17).equals(jdbc.queryForObject(
                            "SELECT current_setting('server_version_num')::int / 10000", Integer.class))) {
                throw unavailable();
            }
            jdbc.execute("SET LOCAL lock_timeout = '5s'");
            jdbc.execute("SET LOCAL statement_timeout = '30s'");
            // 공개 가입과 직렬화. 아래 createSelected도 같은 트랜잭션 잠금을 사용한다.
            jdbc.execute("SELECT pg_advisory_xact_lock(149, 1)");
            var now = provisioner.databaseNow();
            if (!plan.date().equals(now.atZoneSameInstant(SignupCatalog.KST).toLocalDate())) throw unavailable();
            var selection = preCredit==null?pack.require(now):preCredit.require(plan,now);
            for (int slot = 1; slot <= SLOTS; slot++) {
                if (count("SELECT count(*) FROM public.users WHERE login_id=?", plan.loginId(slot)) != 0) {
                    throw new BusinessException(ErrorCode.LOGIN_ID_UNAVAILABLE);
                }
            }
            long existing = count("""
                    SELECT count(DISTINCT user_id) FROM public.bank_account
                    WHERE source_account_key ~ '^SG[0-9]+-'
                    """);
            if (existing > (long) plan.totalLimit() - SLOTS) {
                throw new BusinessException(ErrorCode.SIGNUP_LIMIT_REACHED);
            }
            for (int slot = 1; slot <= SLOTS; slot++) {
                String persona = plan.personas().get(slot - 1);
                String name = slot <= 4 ? "심사위원 0" + slot : slot == 5 ? "발표자" : "예비";
                // 일반 로그인용 비밀번호를 배부하지 않는다. 실제 초대 인증은 #196 별도 구현.
                byte[] random = new byte[32];
                RANDOM.nextBytes(random);
                String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
                Arrays.fill(random, (byte) 0);
                var input = new SignupInput(plan.loginId(slot), raw, name);
                long owner = provisioner.createSelected(input, passwords.encodeForSignup(raw),
                        selection, persona, plan.totalLimit()).owner();
                if(preCredit!=null)preCredit.verify(jdbc,owner,plan.loginId(slot));
                if (count("SELECT count(*) FROM public.bank_account WHERE user_id=? AND source_account_key=?",
                            owner, "SG" + owner + "-" + persona + "-B001") != 1
                        || count("SELECT count(*) FROM public.finance_connection WHERE user_id=?", owner) != 0
                        || count("SELECT count(*) FROM public.analysis_session WHERE user_id=?", owner) != 0
                        || count("SELECT count(*) FROM public.allocation_plan WHERE user_id=?", owner) != 0) {
                    throw unavailable();
                }
            }
            // KST 날짜 경계에서 배치 전체를 롤백한다.
            if (!plan.date().equals(provisioner.databaseNow().atZoneSameInstant(SignupCatalog.KST).toLocalDate())) {
                throw unavailable();
            }
            return SLOTS;
        });
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        if (value == null) throw unavailable();
        return value;
    }

    private static BusinessException unavailable() {
        return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
    }
}
