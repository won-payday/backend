package com.won.payday.global.security;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/** raw BCrypt cost 12를 고정해 계정 유무/비활성 여부로 비용을 구분하지 않는다. */
@Component
public class PasswordVerifier {
    private static final Pattern ACTIVE_HASH = Pattern.compile("\\$2[aby]\\$12\\$[./A-Za-z0-9]{53}");
    private final BCryptPasswordEncoder encoder;
    private final String dummyHash;

    public PasswordVerifier() {
        this(new BCryptPasswordEncoder(12));
    }

    // 단위 테스트에서 동일 비용의 호출 경로를 검증하기 위한 생성자.
    PasswordVerifier(BCryptPasswordEncoder encoder) {
        this.encoder = encoder;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    public static boolean isActiveHash(String hash) {
        return hash != null && ACTIVE_HASH.matcher(hash).matches();
    }

    /** 가입용 신규 해시. 로그인과 동일한 BCrypt 비용 및 UTF-8 바이트 경계를 사용한다. */
    public String encodeForSignup(String raw) {
        if (raw == null || raw.isBlank() || raw.length() < 8
                || raw.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new com.won.payday.global.exception.BusinessException(
                    com.won.payday.global.exception.ErrorCode.INVALID_INPUT);
        }
        return encoder.encode(raw);
    }

    public boolean matches(String raw, String stored) {
        boolean active = isActiveHash(stored);
        // BCrypt의 72바이트 경계를 넘는 비밀번호를 절사하여 인증하지 않는다.
        // API 형식 내에서도 인증 불가능한 값은 같은 비용의 더미 검증 후 401 처리한다.
        boolean admissible = raw != null && !raw.isEmpty()
                && raw.getBytes(StandardCharsets.UTF_8).length <= 72;
        String input = admissible ? raw : "invalid-password-input";
        String candidate = active && admissible ? stored : dummyHash;
        boolean matched;
        try {
            matched = encoder.matches(input, candidate);
        } catch (IllegalArgumentException malformedHash) {
            // 손상된 저장 해시도 인증 실패로 처리하고 더미 검증 비용을 지불한다.
            encoder.matches(input, dummyHash);
            return false;
        }
        return active && admissible && matched;
    }
}
