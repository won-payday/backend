package com.won.payday.admin.service;

import static com.won.payday.admin.dto.AdminDtos.MAX_PAYROLL_TICKET_LENGTH;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 팀 운영자 전용 별도 자격. 고객 JWT/기관 토큰/초대 자격을 관리자 권한으로 사용하지 않는다. */
@Component
public final class AdminAccess {
    private static final Logger LOG = LoggerFactory.getLogger(AdminAccess.class);
    private static final Set<String> ROLES = Set.of("JUDGE", "PRESENTER", "RESERVE", "MEMBER");
    private final Clock clock;
    private final Config config;
    private long window = -1;
    private int reads;
    private int writes;

    public record Approved(long owner, String loginId, String role, String persona) {
        @Override public String toString() { return "AdminApproved[REDACTED]"; }
    }
    private record Config(byte[] tokenHash, byte[] ticketKey, String origin, long start, long end,
                          Map<Long, Approved> approved) {
        @Override public String toString() { return "AdminConfig[REDACTED]"; }
    }

    public AdminAccess(Clock clock,
            @Value("${app.admin.enabled:false}") boolean enabled,
            @Value("${app.admin.access-controls-approved:false}") boolean approved,
            @Value("${app.admin.token:}") String token,
            @Value("${app.admin.ticket-key:}") String ticketKey,
            @Value("${app.admin.origin:}") String origin,
            @Value("${app.admin.starts-at:}") String start,
            @Value("${app.admin.ends-at:}") String end,
            @Value("${app.admin.targets:}") String targets,
            @Value("${app.jwt.secret:}") String jwtKey,
            @Value("${app.payday.mock-payroll-token:}") String bankToken,
            @Value("${app.payday.demo-deposit.token:}") String depositToken,
            @Value("${app.demo-invite.key:}") String inviteKey) {
        this.clock = clock;
        Config parsed = null;
        if (enabled && !approved) LOG.warn("PAYDAY_ADMIN_APPROVAL_REQUIRED_DISABLED");
        if (enabled && approved) {
            try {
                byte[] tokenBytes = key(token);
                byte[] ticketBytes = key(ticketKey);
                if (MessageDigest.isEqual(tokenBytes,ticketBytes)
                        || overlaps(token,tokenBytes,jwtKey,bankToken,depositToken,inviteKey)
                        || overlaps(ticketKey,ticketBytes,jwtKey,bankToken,depositToken,inviteKey))
                    throw new IllegalArgumentException("운영 자격 중복");
                URI uri = URI.create(origin);
                if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                        || !uri.getPath().isEmpty() || uri.getQuery() != null || uri.getFragment() != null
                        || uri.getPort() == 0 || uri.getPort() > 65535) throw new IllegalArgumentException("출처 오류");
                long from = Instant.parse(start).getEpochSecond(), until = Instant.parse(end).getEpochSecond();
                if (from <= 0 || until <= from || until - from > 86400) throw new IllegalArgumentException("행사 기간 오류");
                var mapping = new LinkedHashMap<Long, Approved>();
                var logins = new java.util.HashSet<String>();
                if (!targets.isBlank()) for (String row : targets.split(",", -1)) {
                    String[] parts = row.split(":", -1);
                    if (parts.length != 4) throw new IllegalArgumentException("배정 오류");
                    long owner = Long.parseLong(parts[0]);
                    if (owner <= 0 || !Long.toString(owner).equals(parts[0]) || !parts[1].matches("[A-Z0-9]{1,10}")
                            || !ROLES.contains(parts[2]) || !parts[3].matches("P0[1-5]")
                            || !logins.add(parts[1]) || mapping.putIfAbsent(owner,
                                    new Approved(owner, parts[1], parts[2], parts[3])) != null)
                        throw new IllegalArgumentException("배정 오류");
                }
                if (mapping.size() > 50) throw new IllegalArgumentException("배정 상한");
                parsed = new Config(sha(token), ticketBytes, origin, from, until, Map.copyOf(mapping));
            } catch (RuntimeException invalid) {
                // 일반 고객 인증 기동은 보존하고 값·경로·예외 메시지/stack trace는 기록하지 않는다.
                LOG.warn("PAYDAY_ADMIN_CONFIG_INVALID_DISABLED");
            }
        }
        this.config = parsed;
    }

    private static boolean overlaps(String text, byte[] bytes, String... others) {
        for (String other : others) {
            if (text.equals(other)) return true;
            try { if (MessageDigest.isEqual(bytes, Base64.getDecoder().decode(other))) return true; }
            catch (IllegalArgumentException ignored) { }
            try { if (MessageDigest.isEqual(bytes, Base64.getUrlDecoder().decode(other))) return true; }
            catch (IllegalArgumentException ignored) { }
        }
        return false;
    }

    private static byte[] key(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{43}")) throw new IllegalArgumentException("자격 형식 오류");
        byte[] decoded = Base64.getUrlDecoder().decode(value);
        if (decoded.length != 32 || !Base64.getUrlEncoder().withoutPadding().encodeToString(decoded).equals(value))
            throw new IllegalArgumentException("자격 형식 오류");
        return decoded;
    }

    private static byte[] sha(String value) {
        try { return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)); }
        catch (GeneralSecurityException e) { throw new IllegalStateException("운영 자격 검증 오류"); }
    }

    public boolean active() {
        long now = now();
        return config != null && now >= config.start() && now < config.end();
    }

    public long now() { return clock.instant().getEpochSecond(); }
    public long expiresAt() { requireActive(); return config.end(); }
    public long startsAt() { requireActive(); return config.start(); }
    public String origin() { requireActive(); return config.origin(); }

    public boolean matches(String token) {
        if (!active() || token == null || !token.matches("[A-Za-z0-9_-]{43}")) return false;
        return MessageDigest.isEqual(config.tokenHash(), sha(token));
    }

    public Map<Long, Approved> approved() { requireActive(); return config.approved(); }

    public void requireActive() {
        if (!active()) throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
    }

    /** 승인된 Gateway 전역 제한은 별도 필수. 이 상한은 인증된 단일 WAS의 추가 보호이다. */
    public synchronized boolean admit(boolean write) {
        if (!active()) return false;
        long current = now() / 60;
        if (current < window) return false;
        if (window != current) { window = current; reads = 0; writes = 0; }
        if (write) { if (writes >= 20) return false; writes++; }
        else { if (reads >= 120) return false; reads++; }
        return true;
    }

    public String seal(byte[] data) {
        requireActive();
        String body = Base64.getUrlEncoder().withoutPadding().encodeToString(data);
        String signed = body + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(mac(body));
        if (signed.length() > MAX_PAYROLL_TICKET_LENGTH)
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        return signed;
    }

    public byte[] open(String ticket) {
        requireActive();
        if (ticket == null || ticket.length() > MAX_PAYROLL_TICKET_LENGTH || !ticket.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]{43}"))
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        int split = ticket.indexOf('.');
        String body = ticket.substring(0, split);
        try {
            byte[] signature = Base64.getUrlDecoder().decode(ticket.substring(split + 1));
            if (!MessageDigest.isEqual(mac(body), signature)) throw new IllegalArgumentException("서명 오류");
            return Base64.getUrlDecoder().decode(body);
        } catch (IllegalArgumentException e) { throw new BusinessException(ErrorCode.INVALID_INPUT); }
    }

    private byte[] mac(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(config.ticketKey(), "HmacSHA256"));
            return mac.doFinal(("payday-admin-preview-v1:" + config.start() + ":" + config.end() + ":" + body)
                    .getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) { throw new IllegalStateException("운영 서명 오류"); }
    }
}
