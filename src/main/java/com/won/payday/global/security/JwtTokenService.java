package com.won.payday.global.security;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 기존 JDK HMAC-SHA256 및 Jackson으로 고정 HS256 고객 JWT만 처리한다.
 * 다른 alg/키/토큰 형식, 서명 없는 토큰 및 외부 JWT는 허용하지 않는다.
 */
@Service
public class JwtTokenService {
    public static final long EXPIRES_IN_SECONDS = 3600;
    // 다중 WAS의 작은 시계 차이는 발급 시각 검사에만 허용한다. 만료 유예는 없다.
    private static final long IAT_CLOCK_SKEW_SECONDS = 30;
    private static final String ISSUER = "won-payday";
    private static final String AUDIENCE = "payday-customer-api";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private static final String HEADER = B64.encodeToString(
            "{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    private static final Set<String> CLAIMS = Set.of("iss", "aud", "sub", "iat", "exp", "jti", "cv");
    private static final Set<String> DEMO_CLAIMS = Set.of("iss", "aud", "sub", "iat", "exp", "jti", "cv", "di");
    private final JsonMapper mapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private final byte[] key;
    private final Clock clock;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.won.payday.admin.service.AdminResetRegistry resetRegistry;

    public JwtTokenService(@Value("${app.jwt.secret:}") String secret, Clock clock) {
        this.key = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    public boolean configured() {
        return key.length >= 32;
    }

    public void requireConfigured() {
        if (!configured()) throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
    }

    public String issue(long userId, String currentHash) {
        return issueInternal(userId, currentHash, null, null);
    }

    /** 초대 교환으로만 발급하는 서명된 세션. 보호 요청에서 별도 장부를 반드시 확인한다. */
    public String issueDemo(long userId, String currentHash, UUID inviteId) {
        return issueInternal(userId, currentHash, java.util.Objects.requireNonNull(inviteId), null);
    }

    /** 심사위원 복구 자격의 고정 만료 시각을 넘는 JWT는 발급하지 않는다. */
    public String issueDemo(long userId, String currentHash, UUID inviteId, java.time.Instant expiresAt) {
        return issueInternal(userId, currentHash, java.util.Objects.requireNonNull(inviteId),
                java.util.Objects.requireNonNull(expiresAt));
    }

    private String issueInternal(long userId, String currentHash, UUID inviteId, java.time.Instant expiresAt) {
        requireConfigured();
        if (userId <= 0 || !PasswordVerifier.isActiveHash(currentHash)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        long now = clock.instant().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", ISSUER);
        claims.put("aud", AUDIENCE);
        claims.put("sub", Long.toString(userId));
        claims.put("iat", now);
        long expiry = Math.addExact(now, EXPIRES_IN_SECONDS);
        if (expiresAt != null) expiry = Math.min(expiry, expiresAt.getEpochSecond());
        if (expiry <= now) throw new BusinessException(ErrorCode.UNAUTHORIZED);
        claims.put("exp", expiry);
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("cv", credentialTag(userId, currentHash));
        if (inviteId != null) claims.put("di", inviteId.toString());
        String payload = B64.encodeToString(mapper.writeValueAsBytes(claims));
        String signed = HEADER + "." + payload;
        return signed + "." + B64.encodeToString(hmac(signed));
    }

    /** 서명을 먼저 검증하고 허용된 고정 클레임의 타입/범위/시간을 엄격히 검사한다. */
    public Optional<Claims> verify(String token) {
        if (!configured() || token == null || token.length() > 4096) return Optional.empty();
        try {
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3 || !HEADER.equals(parts[0])) return Optional.empty();
            byte[] signature = decodeCanonical(parts[2]);
            if (signature.length != 32
                    || !MessageDigest.isEqual(signature, hmac(parts[0] + "." + parts[1]))) {
                return Optional.empty();
            }
            Map<?, ?> data = mapper.readValue(decodeCanonical(parts[1]), Map.class);
            if (data == null || !(data.keySet().equals(CLAIMS) || data.keySet().equals(DEMO_CLAIMS))
                    || !ISSUER.equals(data.get("iss")) || !AUDIENCE.equals(data.get("aud"))
                    || !(data.get("sub") instanceof String sub)
                    || !(data.get("jti") instanceof String jti)
                    || !(data.get("cv") instanceof String tag)) {
                return Optional.empty();
            }
            long userId = Long.parseLong(sub);
            if (userId <= 0 || !Long.toString(userId).equals(sub)
                    || !UUID.fromString(jti).toString().equals(jti)
                    || decodeCanonical(tag).length != 32) return Optional.empty();
            long iat = integer(data.get("iat"));
            long exp = integer(data.get("exp"));
            long now = clock.instant().getEpochSecond();
            if (iat < 0 || iat > Math.addExact(now, IAT_CLOCK_SKEW_SECONDS)
                    || exp <= iat || exp > Math.addExact(iat, EXPIRES_IN_SECONDS)
                    || (!data.containsKey("di") && exp != Math.addExact(iat, EXPIRES_IN_SECONDS))
                    || now >= exp) return Optional.empty();
            UUID inviteId = null;
            if (data.containsKey("di")) {
                if (!(data.get("di") instanceof String id)) return Optional.empty();
                inviteId = UUID.fromString(id);
                if (!inviteId.toString().equals(id)) return Optional.empty();
            }
            return Optional.of(new Claims(userId, tag, inviteId));
        } catch (RuntimeException invalidToken) {
            // 파싱·서명·클레임 오류의 원문/토큰을 로그에 남기지 않는다.
            return Optional.empty();
        }
    }

    /** 비활성화 또는 새 해시로 교체되면 이전 JWT를 거절한다. 해시 자체는 클레임에 넣지 않는다. */
    public boolean matchesCurrentCredential(Claims claims, String hash) {
        if (!configured() || !PasswordVerifier.isActiveHash(hash)) return false;
        return MessageDigest.isEqual(
                credentialTag(claims.userId(), hash).getBytes(StandardCharsets.US_ASCII),
                claims.credentialTag().getBytes(StandardCharsets.US_ASCII));
    }

    private String credentialTag(long id, String hash) {
        long generation=resetRegistry==null?0:resetRegistry.generation(id);
        return B64.encodeToString(hmac(generation==0?"credential-v1:"+id+":"+hash:
                "credential-reset-v1:"+id+":"+generation+":"+hash));
    }

    private byte[] hmac(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("JWT 서명 처리 실패");
        }
    }

    private static byte[] decodeCanonical(String value) {
        byte[] decoded = DECODER.decode(value);
        if (!B64.encodeToString(decoded).equals(value)) throw new IllegalArgumentException("JWT 형식 오류");
        return decoded;
    }

    private static long integer(Object value) {
        if (value instanceof Integer i) return i.longValue();
        if (value instanceof Long l) return l;
        throw new IllegalArgumentException("JWT 시간 형식 오류");
    }

    public record Claims(long userId, String credentialTag, UUID demoInviteId) {
        public Claims(long userId, String credentialTag) { this(userId, credentialTag, null); }
        @Override public String toString() { return "Claims[userId=" + userId + ", credentialTag=REDACTED]"; }
    }
}
