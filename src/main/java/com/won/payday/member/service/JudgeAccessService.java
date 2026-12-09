package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.JwtTokenService;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.dto.SignupInput;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 공통 QR 전용. 자동 생성 계정은 일반 로그인과 분리하고 PostgreSQL에서 가입을 직렬화한다. */
@Service
public class JudgeAccessService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long TTL = 14_400;
    private static final Instant OPEN_START = Instant.parse("1970-01-01T00:00:00Z");
    private static final Instant OPEN_END = Instant.parse("9999-12-31T23:59:59Z");
    private final Environment env;
    private final JdbcTemplate jdbc;
    private final SignupCatalog catalog;
    private final SignupProvisioner provisioner;
    private final SignupAdmission admission;
    private final PasswordVerifier passwords;
    private final JwtTokenService tokens;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final JudgePreCreditCatalog preCredit=JudgePreCreditCatalog.load();

    public JudgeAccessService(Environment env, JdbcTemplate jdbc, SignupCatalog catalog,
            SignupProvisioner provisioner, SignupAdmission admission, PasswordVerifier passwords,
            JwtTokenService tokens, Clock clock, PlatformTransactionManager manager) {
        this.env = env;
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.provisioner = provisioner;
        this.admission = admission;
        this.passwords = passwords;
        this.tokens = tokens;
        this.clock = clock;
        this.transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    private record Config(UUID event, Instant start, Instant end, String origin, byte[] key, int limit) {}
    private record Credential(String raw, String loginId, String password, Instant expires) {}
    public record Prepared(String cookie, long maxAge) {
        @Override public String toString() { return "Prepared[REDACTED]"; }
    }
    private record Account(long id, String name, String hash) {}

    public static boolean reserved(String loginId) {
        return loginId != null && loginId.matches("J9[A-F0-9]{8}");
    }

    private Config config() {
        try {
            if (!env.getProperty("app.judge.enabled", Boolean.class, false)
                    || !env.getProperty("app.judge.access-controls-approved", Boolean.class, false)) throw unavailable();
            UUID event = UUID.fromString(env.getRequiredProperty("app.judge.event"));
            Instant start = Instant.parse(env.getProperty("app.judge.starts-at", OPEN_START.toString()));
            Instant end = Instant.parse(env.getProperty("app.judge.ends-at", OPEN_END.toString()));
            String origin = env.getRequiredProperty("app.judge.origin");
            byte[] key = Base64.getUrlDecoder().decode(env.getRequiredProperty("app.judge.key"));
            int limit = env.getRequiredProperty("app.judge.max-accounts", Integer.class);
            var uri = java.net.URI.create(origin);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null || !uri.getPath().isEmpty()
                    || key.length != 32 || limit < 1 || limit > 50
                    || !end.isAfter(start)
                    || clock.instant().isBefore(start) || !clock.instant().isBefore(end)) throw unavailable();
            return new Config(event, start, end, origin, key, limit);
        } catch (RuntimeException invalid) { throw unavailable(); }
    }

    /** 운영자 현황은 명시적으로 한정된 현재 행사만 조회한다. 기기 자격 4시간과 별개다. */
    public record AdminWindow(java.time.OffsetDateTime startsAt, java.time.OffsetDateTime endsAt, int maxAccounts) {}

    public AdminWindow adminWindow() {
        try {
            Config c=config();
            // #217의 열린 인증 범위를 현재 행사 증빙으로 사용하지 않는다.
            // 양쪽이 모두 명시된 유한 범위이고 현재 활성 설정일 때만 반환한다.
            if(!c.start().isAfter(OPEN_START)||!c.end().isBefore(OPEN_END))return null;
            return new AdminWindow(c.start().atOffset(java.time.ZoneOffset.UTC),
                    c.end().atOffset(java.time.ZoneOffset.UTC),effectiveLimit(c));
        } catch(BusinessException unavailable) {
            return null;
        }
    }

    // CI는 실제 생성한 격리 검토 자료를 동일한 로더로 검증한다.
    JudgePreCreditCatalog payrollCatalog() { return preCredit; }

    /** 파일이 존재하지만 미승인/손상된 경우도 신규 입금 전 모드로 간주하고 우회하지 않는다. */
    public boolean payrollPackConfigured() { return payrollCatalog().configured(); }

    private int effectiveLimit(Config c) {
        return payrollPackConfigured()?Math.min(c.limit(),JudgePreCreditCatalog.PERSONAS.size()):c.limit();
    }

    /** 조회/지급은 기존 행사 승인과 정확한 당일 자료가 함께 있는 경우만 가능하다. */
    public List<String> approvedPayrollPersonas(java.time.LocalDate date) {
        return adminWindow()==null?List.of():payrollCatalog().personas(date);
    }

    public void requireOrigin(List<String> origins) {
        if (!origins.equals(List.of(config().origin()))) throw new BusinessException(ErrorCode.FORBIDDEN);
    }

    private static String hmac(Config c, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(c.key(), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) { throw unavailable(); }
    }

    private Credential credential(Config c, String raw) {
        if (raw == null || !raw.matches("[A-Za-z0-9_-]{43}\\.[0-9]{1,12}\\.[A-Za-z0-9_-]{43}")) return null;
        String[] p = raw.split("\\.");
        String signed = c.event() + ":" + p[0] + ":" + p[1];
        if (!MessageDigest.isEqual(hmac(c, "cookie:" + signed).getBytes(StandardCharsets.US_ASCII),
                p[2].getBytes(StandardCharsets.US_ASCII))) return null;
        Instant exp = Instant.ofEpochSecond(Long.parseLong(p[1]));
        if (!clock.instant().isBefore(exp) || exp.isAfter(clock.instant().plusSeconds(TTL))) return null;
        String loginId = "J9" + HexFormat.of().withUpperCase().formatHex(
                Base64.getUrlDecoder().decode(hmac(c, "id:" + signed)), 0, 4);
        return new Credential(raw, loginId, hmac(c, "password:" + signed), exp);
    }

    /** 계정 생성보다 먼저 쿠키를 발급해 응답 유실 시 동일 자격으로 재시도한다. */
    public Prepared prepare(String existing) {
        Config c = config();
        Credential current = credential(c, existing);
        if (current == null) {
            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            String nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            long exp = clock.instant().getEpochSecond() + TTL;
            String raw = nonce + "." + exp + "." + hmac(c, "cookie:" + c.event() + ":" + nonce + ":" + exp);
            current = credential(c, raw);
        }
        if (current == null) throw unavailable();
        return new Prepared(current.raw(), current.expires().getEpochSecond() - clock.instant().getEpochSecond());
    }

    public LoginData enter(String raw) {
        Config c = config();
        Credential access = credential(c, raw);
        if (access == null) throw new BusinessException(ErrorCode.DEMO_INVITE_INVALID);
        tokens.requireConfigured();
        try (var permit = admission.acquire()) {
            Account account = transaction.execute(status -> {
                jdbc.execute("SET LOCAL lock_timeout = '5s'");
                jdbc.execute("SET LOCAL statement_timeout = '30s'");
                jdbc.execute("SELECT pg_advisory_xact_lock(149, 1)");
                if (!clock.instant().isBefore(access.expires())) throw unavailable();
                List<Account> existing = jdbc.query("""
                        SELECT id,name,password_hash FROM public.users WHERE login_id=? AND created_at>=? AND created_at<?
                        """, (rs,n) -> new Account(rs.getLong(1),rs.getString(2),rs.getString(3)),
                        access.loginId(), java.time.OffsetDateTime.ofInstant(c.start(),java.time.ZoneOffset.UTC),
                        java.time.OffsetDateTime.ofInstant(c.end(),java.time.ZoneOffset.UTC));
                if (!existing.isEmpty()) {
                    Account found = existing.getFirst();
                    if (!passwords.matches(access.password(), found.hash()))
                        throw new BusinessException(ErrorCode.LOGIN_ID_UNAVAILABLE);
                    return found;
                }
                Long count = jdbc.queryForObject("""
                        SELECT count(*) FROM public.users WHERE login_id ~ '^J9[A-F0-9]{8}$' AND created_at>=? AND created_at<?
                        """, Long.class, java.time.OffsetDateTime.ofInstant(c.start(),java.time.ZoneOffset.UTC),
                        java.time.OffsetDateTime.ofInstant(c.end(),java.time.ZoneOffset.UTC));
                if (count == null || count >= effectiveLimit(c)) throw new BusinessException(ErrorCode.SIGNUP_LIMIT_REACHED);
                var now=provisioner.databaseNow();
                var pack=payrollCatalog();
                SignupCatalog.Selection selection;
                String persona;
                if(pack.configured()) {
                    if(adminWindow()==null)throw unavailable();
                    catalog.requirePrepared();
                    var choice=pack.choose(now,count);
                    requireAssignedSlots(c,now,count);
                    selection=choice.selection();persona=choice.persona();
                } else {
                    selection=catalog.requireSelection(now);
                    persona=SignupCatalog.PERSONAS.get(RANDOM.nextInt(SignupCatalog.PERSONAS.size()));
                }
                String hash = passwords.encodeForSignup(access.password());
                String name = String.format(java.util.Locale.ROOT, "심사위원%02d", count + 1);
                var created = provisioner.createSelected(new SignupInput(access.loginId(), access.password(), name),
                        hash, selection, persona, catalog.maxAccounts());
                if (!clock.instant().isBefore(access.expires())) throw unavailable();
                return new Account(created.owner(), created.name(), hash);
            });
            if (account == null) throw unavailable();
            long remaining = Math.min(JwtTokenService.EXPIRES_IN_SECONDS, access.expires().getEpochSecond()-clock.instant().getEpochSecond());
            if (remaining < 1) throw unavailable();
            return new LoginData(tokens.issueDemo(account.id(), account.hash(), c.event(), access.expires()), "Bearer", remaining,
                    new LoginData.User("user_" + account.id(), account.name()));
        } catch (org.springframework.dao.DataAccessException unavailable) { throw unavailable(); }
    }

    private record AssignedSlot(String name,String persona) {}

    /** 동일 가입 잠금 안에서 기존 슬롯이 오늘의 입금 전 P01..Pn인지 확인한다.
     * 표준 랜덤 계정이 섞이거나 중복/누락된 슬롯이 있으면 추가 발급하지 않는다.
     * 기존 계정의 복구, 원장 및 이미 지급된 계정은 변경하지 않는다.
     */
    private void requireAssignedSlots(Config c,java.time.OffsetDateTime now,long count) {
        if(count==0)return;
        var day=now.atZoneSameInstant(SignupCatalog.KST).toLocalDate();
        var start=java.time.OffsetDateTime.ofInstant(c.start(),java.time.ZoneOffset.UTC);
        var end=java.time.OffsetDateTime.ofInstant(c.end(),java.time.ZoneOffset.UTC);
        var slots=jdbc.query("""
                SELECT u.name,substring(b.source_account_key from '(P0[1-4])-B001$') AS persona
                FROM public.users u JOIN public.bank_account b ON b.user_id=u.id AND b.institution_code='0010001'
                WHERE u.login_id ~ '^J9[A-F0-9]{8}$' AND u.created_at>=? AND u.created_at<?
                  AND u.created_at>=? AND u.created_at<?
                  AND b.source_account_key=concat('SG',u.id,'-',substring(b.source_account_key from '(P0[1-4])-B001$'),'-B001')
                  AND NOT EXISTS(SELECT 1 FROM public.bank_account other WHERE other.user_id=u.id
                    AND other.institution_code='0010001'
                    AND other.source_account_key ~ ('^SG'||u.id||'-P0[1-5]-B001$')
                    AND other.source_account_key<>b.source_account_key)
                  AND EXISTS(SELECT 1 FROM public.finance_sync f WHERE f.user_id=u.id
                    AND f.source_system='MOCK_MYDATA' AND f.endpoint_code='BANK-001'
                    AND f.scope_key=concat(substring(b.source_account_key from '(P0[1-4])-B001$'),':MOCK_AGGREGATED'))
                  AND NOT EXISTS(SELECT 1 FROM public.finance_sync f WHERE f.user_id=u.id
                    AND f.source_system='MOCK_MYDATA' AND f.endpoint_code='BANK-001'
                    AND f.scope_key ~ '^P0[1-5]:MOCK_AGGREGATED$'
                    AND f.scope_key<>concat(substring(b.source_account_key from '(P0[1-4])-B001$'),':MOCK_AGGREGATED'))
                  AND EXISTS(SELECT 1 FROM public.product_terms t
                    WHERE t.terms_version LIKE ? AND t.rules_json->>'source'='MOCK_CONTRACT'
                      AND (EXISTS(SELECT 1 FROM public.loan l WHERE l.user_id=u.id AND l.applied_terms_id=t.id)
                        OR EXISTS(SELECT 1 FROM public.savings_contract s WHERE s.user_id=u.id AND s.applied_terms_id=t.id)))
                ORDER BY u.id
                """,(rs,n)->new AssignedSlot(rs.getString("name"),rs.getString("persona")),
                start,end,day.atStartOfDay(SignupCatalog.KST).toOffsetDateTime(),
                day.plusDays(1).atStartOfDay(SignupCatalog.KST).toOffsetDateTime(),
                "%-PRECREDIT-V1-"+day.toString().replace("-",""));
        if(slots.size()!=count)throw unavailable();
        for(int i=0;i<slots.size();i++){
            var slot=slots.get(i);
            if(!JudgePreCreditCatalog.PERSONAS.get(i).equals(slot.persona())
                    ||!String.format(java.util.Locale.ROOT,"심사위원%02d",i+1).equals(slot.name()))
                throw unavailable();
        }
    }

    /** 기존 JWT에 행사 UUID를 넣어 일반 로그인과 구분한다. JWT/계정 해시는 기존 필터가 검증한다. */
    public boolean sessionActive(long owner, UUID event) {
        try {
            Config c = config();
            return c.event().equals(event) && ownerActive(c, owner);
        } catch (BusinessException unavailable) { return false; }
    }

    public boolean ownsEvent(UUID event) {
        return event != null && event.toString().equals(env.getProperty("app.judge.event", ""));
    }

    public boolean activeOwner(long owner, UUID event) { return sessionActive(owner, event); }

    private boolean ownerActive(Config c, long owner) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM public.users WHERE id=? AND login_id ~ '^J9[A-F0-9]{8}$'
                  AND created_at>=? AND created_at<? AND created_at>?)
                """, Boolean.class, owner, java.time.OffsetDateTime.ofInstant(c.start(),java.time.ZoneOffset.UTC),
                java.time.OffsetDateTime.ofInstant(c.end(),java.time.ZoneOffset.UTC),
                java.time.OffsetDateTime.ofInstant(clock.instant().minusSeconds(TTL),java.time.ZoneOffset.UTC)));
    }

    private static BusinessException unavailable() { return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE); }
}
