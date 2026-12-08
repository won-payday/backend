package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.JwtTokenService;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.DemoInviteInput;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.repository.PaydayUserRepository;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** 기존 계정/JWT만 사용한다. 신규 가입·동의·금융 쓰기 없음. 설정 누락 시 기존 로그인은 유지한다. */
@Service
@Slf4j
public class DemoInviteService {
    private final DemoInviteConfig config;
    private final DemoInviteLedger ledger;
    private final PaydayUserRepository users;
    private final JwtTokenService tokens;
    private final Clock clock;

    @Autowired
    public DemoInviteService(PaydayUserRepository users, JwtTokenService tokens, Clock clock,
            @Value("${app.demo-invite.enabled:false}") boolean enabled,
            @Value("${app.demo-invite.access-controls-approved:false}") boolean approved,
            @Value("${app.demo-invite.path:}") String path,
            @Value("${app.demo-invite.event:}") String event,
            @Value("${app.demo-invite.key:}") String key,
            @Value("${app.jwt.secret:}") String jwtKey,
            @Value("${app.demo-invite.origin:}") String origin,
            @Value("${app.demo-invite.starts-at:}") String start,
            @Value("${app.demo-invite.ends-at:}") String end,
            @Value("${app.demo-invite.global-limit:0}") int global,
            @Value("${app.demo-invite.peer-limit:0}") int peer,
            @Value("${app.demo-invite.owner-limit:0}") int owner,
            @Value("${app.demo-invite.allowed-owners:}") String allowedOwners) {
        this(configured(enabled, approved, path, event, key, jwtKey, origin, start, end,
                global, peer, owner, allowedOwners), users, tokens, clock);
    }

    DemoInviteService(DemoInviteConfig config, PaydayUserRepository users, JwtTokenService tokens, Clock clock) {
        this.config = config;
        this.ledger = config == null ? null : new DemoInviteLedger(config, clock);
        this.users = users;
        this.tokens = tokens;
        this.clock = clock;
    }

    private static DemoInviteConfig configured(boolean enabled, boolean approved, String path, String event,
            String key, String jwtKey, String origin, String start, String end, int global, int peer,
            int owner, String allowedOwners) {
        if (!enabled) return null;
        if (!approved) {
            log.warn("DEMO_INVITE_APPROVAL_REQUIRED_DISABLED");
            return null;
        }
        if (java.util.Objects.equals(key, jwtKey)) {
            log.warn("DEMO_INVITE_CONFIG_INVALID_DISABLED");
            return null;
        }
        try { return DemoInviteConfig.parse(path, event, key, origin, start, end, global, peer, owner, allowedOwners); }
        catch (RuntimeException invalid) {
            // 일반 로그인/회원가입 기동은 유지. 값·경로·예외 메시지/stack trace는 기록하지 않는다.
            log.warn("DEMO_INVITE_CONFIG_INVALID_DISABLED");
            return null;
        }
    }

    public void requireOrigin(List<String> origin) {
        requireActive();
        if (!List.of(config.origin()).equals(origin)) throw new BusinessException(ErrorCode.FORBIDDEN);
    }

    public LoginData exchange(DemoInviteInput input, String peer) {
        requireActive();
        tokens.requireConfigured();
        try {
            return ledger.exchange(input.kind(), input.credential(), peer, entry -> {
                long owner = entry.owner();
                var user = users.findById(owner).orElse(null);
                if (user == null || !DemoAccountBatch.isReserved(user.getLoginId())
                        || !PasswordVerifier.isActiveHash(user.passwordHashForAuthentication())) return null;
                if (!java.security.MessageDigest.isEqual(entry.accountTag().getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                        ledger.accountTag(owner, user.getLoginId(), user.passwordHashForAuthentication())
                                .getBytes(java.nio.charset.StandardCharsets.US_ASCII))) return null;
                long remaining = config.endsAt() - clock.instant().getEpochSecond();
                if (remaining < 1) return null;
                return new LoginData(tokens.issueDemo(owner, user.passwordHashForAuthentication(), entry.id()),
                        "Bearer", Math.min(JwtTokenService.EXPIRES_IN_SECONDS, remaining),
                        new LoginData.User("user_" + owner, user.getName()));
            });
        } catch (DataAccessException unavailable) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
    }

    public boolean sessionActive(long owner, UUID invite) {
        return ledger != null && ledger.sessionActive(owner, invite);
    }

    private void requireActive() {
        if (ledger == null || !config.active(clock.instant().getEpochSecond()))
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
    }
}
