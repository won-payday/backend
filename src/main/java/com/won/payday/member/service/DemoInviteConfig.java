package com.won.payday.member.service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** 행사 전용 승인 설정. 실제 자격·비밀값을 문자열 표현으로 내보내지 않는다. */
public record DemoInviteConfig(Path path, UUID event, String secret, String origin, long startsAt, long endsAt,
                               int globalLimit, int peerLimit, int ownerLimit, Set<Long> owners) {
    public DemoInviteConfig {
        var uri = URI.create(origin);
        byte[] key = Base64.getUrlDecoder().decode(secret);
        if (path == null || !path.isAbsolute() || !path.normalize().equals(path) || path.getParent() == null
                || event == null || key.length != 32
                || !Base64.getUrlEncoder().withoutPadding().encodeToString(key).equals(secret)
                || !"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || !uri.getPath().isEmpty() || uri.getQuery() != null || uri.getFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65535
                || startsAt <= 0 || endsAt <= startsAt || endsAt - startsAt > 86400
                || globalLimit < 1 || globalLimit > 1000 || peerLimit < 1 || peerLimit > globalLimit
                || ownerLimit < 1 || ownerLimit > globalLimit || owners == null
                || owners.size() < 4 || owners.size() > 6 || owners.stream().anyMatch(id -> id == null || id <= 0))
            throw new IllegalArgumentException("초대 운영 설정 불일치");
        owners = Set.copyOf(owners);
    }

    public static DemoInviteConfig parse(String path, String event, String secret, String origin,
            String start, String end, int global, int peer, int owner, String allowedOwners) {
        var owners = new HashSet<Long>();
        for (String value : allowedOwners.split(",", -1)) {
            long id = Long.parseLong(value);
            if (!Long.toString(id).equals(value) || !owners.add(id))
                throw new IllegalArgumentException("승인 고객 목록 불일치");
        }
        return new DemoInviteConfig(Path.of(path), UUID.fromString(event), secret, origin,
                Instant.parse(start).getEpochSecond(), Instant.parse(end).getEpochSecond(), global, peer, owner, owners);
    }

    boolean active(long now) { return now >= startsAt && now < endsAt; }

    String mac(String domain, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Base64.getUrlDecoder().decode(secret), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((domain + ":" + event + ":" + value)
                    .getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("초대 HMAC 처리 실패");
        }
    }

    @Override public String toString() { return "DemoInviteConfig[REDACTED]"; }
}
