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

    public LoginData enter(String raw) {
        tokens.requireConfigured();
        catalog.requireStudentPrepared();
        Credential access = credential(raw);
        if (access == null) throw new BusinessException(ErrorCode.INVALID_INPUT);
        try (var permit = admission.acquire()) {
            Account account = transaction.execute(status -> {
                jdbc.execute("SET LOCAL lock_timeout = '5s'");
                jdbc.execute("SET LOCAL statement_timeout = '30s'");
                // 모든 신규 가입과 같은 DB 잠금: 다중 WAS에서도 동일 복구 자격과 정원을 직렬화한다.
                jdbc.execute("SELECT pg_advisory_xact_lock(149, 1)");
                if (!clock.instant().isBefore(access.expires())) throw unavailable();
                var existing = jdbc.query("""
                        SELECT u.id,u.name,u.password_hash,EXISTS(
                            SELECT 1 FROM public.bank_account b WHERE b.user_id=u.id
                            AND b.source_account_key=concat('SG',u.id,'-P01-B001')
                        ) FROM public.users u WHERE u.login_id=?
                        """, (rs,n) -> new Account(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getBoolean(4)),
                        access.loginId());
                if (!existing.isEmpty()) {
                    Account found = existing.getFirst();
                    // ID 충돌·수동 가입·초기화로 자격이 달라지면 다른 고객을 복구하지 않는다.
                    if (!found.ownedP01() || !passwords.matches(access.password(), found.hash()))
                        throw new BusinessException(ErrorCode.LOGIN_ID_UNAVAILABLE);
                    return found;
                }
                var selection = catalog.requireStudentSelection(provisioner.databaseNow());
                String hash = passwords.encodeForSignup(access.password());
                var input = new SignupInput(access.loginId(), access.password(), "학생" + access.loginId().substring(3));
                var created = provisioner.createSelected(input, hash, selection, "P01", catalog.maxAccounts());
                if (!clock.instant().isBefore(access.expires())) throw unavailable();
                return new Account(created.owner(), created.name(), hash, true);
            });
            if (account == null || !clock.instant().isBefore(access.expires())) throw unavailable();
            // 학생은 일반 고객 JWT만 발급한다. 심사위원/초대 세션 또는 실모델 자격을 만들지 않는다.
            return new LoginData(tokens.issue(account.id(), account.hash()), "Bearer", JwtTokenService.EXPIRES_IN_SECONDS,
                    new LoginData.User("user_" + account.id(), account.name()));
        } catch (DataAccessException unavailable) { throw unavailable(); }
    }

    private static BusinessException unavailable() {
        return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
    }
}
