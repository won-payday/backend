package com.won.payday.notification.service;

import java.net.URI;
import java.util.Locale;
import java.util.Map;

/** 브라우저가 제공하는 외부 푸시 서비스만 허용한다. 임의 URL 전송 금지. */
final class PushEndpoint {
    private static final Map<String,String> PREFIX = Map.of(
            "fcm.googleapis.com", "/fcm/send/",
            "updates.push.services.mozilla.com", "/wpush/v2/",
            "web.push.apple.com", "/");

    private PushEndpoint() {}

    static URI validate(String value) {
        if (value == null || value.length() > 2048 || !value.matches("[!-~]+"))
            throw new IllegalArgumentException("지원하지 않는 푸시 주소");
        URI uri = URI.create(value);
        String host = uri.getHost();
        if (!"https".equals(uri.getScheme()) || host == null || !host.equals(host.toLowerCase(Locale.ROOT))
                || !PREFIX.containsKey(host) || uri.getPort() != -1
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !host.equals(uri.getRawAuthority()))
            throw new IllegalArgumentException("지원하지 않는 푸시 주소");
        String path = uri.getRawPath(), prefix = PREFIX.get(host);
        boolean allowed = path.startsWith(prefix) && path.length() > prefix.length()
                && path.substring(prefix.length()).matches("[A-Za-z0-9_.~:+/=-]+")
                && !path.contains("//") && !path.contains("/../") && !path.endsWith("/..")
                && !path.contains("/./") && !path.endsWith("/.");
        // 일부 Chromium 구독은 /wp/ 경로를 사용한다.
        if ("fcm.googleapis.com".equals(host) && path.startsWith("/wp/"))
            allowed = path.length() > 4 && path.substring(4).matches("[A-Za-z0-9_.~:+/=-]+")
                    && !path.contains("//") && !path.contains("/../") && !path.endsWith("/..")
                    && !path.contains("/./") && !path.endsWith("/.");
        if (!allowed) throw new IllegalArgumentException("지원하지 않는 푸시 주소");
        return uri;
    }
}
