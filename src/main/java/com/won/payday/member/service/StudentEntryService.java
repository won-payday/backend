package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.JwtTokenService;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.dto.SignupInput;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 학생 QR 전용. 심사위원 행사 자격 없이 기존 학생 P01 가입 계약을 재사용한다. */
@Service
public class StudentEntryService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long TTL = 14_400;
    private static final BigInteger ID_SPACE = BigInteger.valueOf(36).pow(7);
    private final byte[] key;
    private final JdbcTemplate jdbc;
    private final SignupCatalog catalog;
    private final SignupProvisioner provisioner;
    private final SignupAdmission admission;
    private final PasswordVerifier passwords;
    private final JwtTokenService tokens;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public StudentEntryService(@Value("${app.jwt.secret:}") String secret, JdbcTemplate jdbc,
            SignupCatalog catalog, SignupProvisioner provisioner, SignupAdmission admission,
            PasswordVerifier passwords, JwtTokenService tokens, Clock clock, PlatformTransactionManager manager) {
        this.key = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.provisioner = provisioner;
        this.admission = admission;
        this.passwords = passwords;
        this.tokens = tokens;
        this.clock = clock;
        this.transaction = new TransactionTemplate(manager);
    }

    public record Prepared(String cookie, long maxAge) {
        @Override public String toString() { return "Prepared[REDACTED]"; }
    }
    private record Credential(String raw, String loginId, String password, Instant expires) {
        @Override public String toString() { return "Credential[REDACTED]"; }
    }
    private record Account(long id, String name, String hash, boolean ownedP01) {
        @Override public String toString() { return "Account[REDACTED]"; }
    }

    private String hmac(String purpose, String value) {
        if (key.length < 32) throw unavailable();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            // 기존 JWT 서명 및 심사위원 자격과 도메인을 분리한다.
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal(("student-entry-v1:" + purpose + ":" + value).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) { throw unavailable(); }
    }

    private Credential credential(String raw) {
        if (raw == null || !raw.matches("[A-Za-z0-9_-]{43}\\.[0-9]{1,12}\\.[A-Za-z0-9_-]{43}")) return null;
        String[] parts = raw.split("\\.");
        String signed = parts[0] + "." + parts[1];
        if (!MessageDigest.isEqual(hmac("cookie", signed).getBytes(StandardCharsets.US_ASCII),
                parts[2].getBytes(StandardCharsets.US_ASCII))) return null;
        Instant expires = Instant.ofEpochSecond(Long.parseLong(parts[1]));
        if (!clock.instant().isBefore(expires) || expires.isAfter(clock.instant().plusSeconds(TTL))) return null;
        String suffix = new BigInteger(1, Base64.getUrlDecoder().decode(hmac("id", signed)))
                .mod(ID_SPACE).toString(36).toUpperCase(Locale.ROOT);
        String loginId = "STU" + "0".repeat(7 - suffix.length()) + suffix;
        return new Credential(raw, loginId, hmac("password", signed), expires);
    }

    /** 생성 전 복구 쿠키를 발급하므로 enter 응답 유실 시 같은 계정을 복구할 수 있다. */
    public Prepared prepare(String existing) {
        tokens.requireConfigured();
        catalog.requireStudentPrepared();
        try (var permit = admission.acquireAvailability()) {
            Credential current = credential(existing);
            if (current == null) {
                byte[] nonce = new byte[32];
                RANDOM.nextBytes(nonce);
                String signed = Base64.getUrlEncoder().withoutPadding().encodeToString(nonce)
                        + "." + (clock.instant().getEpochSecond() + TTL);
                current = credential(signed + "." + hmac("cookie", signed));
            }
            if (current == null) throw unavailable();
            return new Prepared(current.raw(), current.expires().getEpochSecond() - clock.instant().getEpochSecond());
        }
    }

    private Account findAccount(String loginId) {
        var rows = jdbc.query("""
                SELECT u.id,u.name,u.password_hash,EXISTS(
                    SELECT 1 FROM public.bank_account b WHERE b.user_id=u.id
                    AND b.source_account_key=concat('SG',u.id,'-P01-B001')
                ) FROM public.users u WHERE u.login_id=?
                """, (rs,n) -> new Account(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getBoolean(4)),
                loginId);
        if (rows.size() > 1) throw unavailable();
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private record Entry(Account account, boolean created) {}

    /** BCrypt는 전역 가입 락 및 DB 트랜잭션 밖에서만 실행한다. */
    private Account recover(Credential access, Account found) {
        if (!found.ownedP01() || !passwords.matches(access.password(), found.hash()))
            throw new BusinessException(ErrorCode.LOGIN_ID_UNAVAILABLE);
        // 검증 중 해시 회전/계정 교체/소유 원천 삭제가 발생했다면 이전 스냅샷으로 발급하지 않는다.
        Account current = findAccount(access.loginId());
        if (current == null || current.id() != found.id() || !current.ownedP01()
                || !java.util.Objects.equals(current.hash(), found.hash()))
            throw new BusinessException(ErrorCode.LOGIN_ID_UNAVAILABLE);
        return current;
    }

    public LoginData enter(String raw) {
        tokens.requireConfigured();
        catalog.requireStudentPrepared();
        Credential access = credential(raw);
        if (access == null) throw new BusinessException(ErrorCode.INVALID_INPUT);
        try (var permit = admission.acquire()) {
            Account existing = findAccount(access.loginId());
            Account account;
            if (existing != null) {
                // 이미 생성된 계정은 신규 가입 전역 락이나 프로비저닝 없이 복구한다.
                account = recover(access, existing);
            } else {
                var selection = catalog.requireStudentSelection(provisioner.databaseNow());
                String hash = passwords.encodeForSignup(access.password());
                if (!clock.instant().isBefore(access.expires())) throw unavailable();
                Entry result = transaction.execute(status -> {
                    jdbc.execute("SET LOCAL lock_timeout = '5s'");
                    jdbc.execute("SET LOCAL statement_timeout = '30s'");
                    // 다중 WAS의 정원·중복·금융 원천 원자성 유지. BCrypt는 여기서 실행하지 않는다.
                    jdbc.execute("SELECT pg_advisory_xact_lock(149, 1)");
                    if (!clock.instant().isBefore(access.expires())) throw unavailable();
                    // 락 대기 중 동일 자격의 요청이 먼저 커밋했을 수 있다.
                    Account raced = findAccount(access.loginId());
                    if (raced != null) return new Entry(raced, false);
                    var input = new SignupInput(access.loginId(), access.password(), "학생" + access.loginId().substring(3));
                    var created = provisioner.createSelected(input, hash, selection, "P01", catalog.maxAccounts());
                    if (!clock.instant().isBefore(access.expires())) throw unavailable();
                    return new Entry(new Account(created.owner(), created.name(), hash, true), true);
                });
                if (result == null) throw unavailable();
                // 동일 자격 경쟁/ID 충돌도 락 해제 후 BCrypt를 수행한다.
                account = result.created() ? result.account() : recover(access, result.account());
            }
            if (!clock.instant().isBefore(access.expires())) throw unavailable();
            // 기존 계정 해시에 묶인 일반 고객 JWT만 발급한다. 보호 요청에서 현재 해시를 다시 검사한다.
            return new LoginData(tokens.issue(account.id(), account.hash()), "Bearer", JwtTokenService.EXPIRES_IN_SECONDS,
                    new LoginData.User("user_" + account.id(), account.name()));
        } catch (DataAccessException unavailable) { throw unavailable(); }
    }

    private static BusinessException unavailable() {
        return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
    }
}
