package com.won.payday.member.service;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

/** QR은 256비트, PC 코드는 60비트. 발급 원문은 운영자에게만 1회 전달한다. */
public final class DemoInviteCredential {
    public enum Kind { QR, PC_CODE }
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private DemoInviteCredential() {}

    public static String generate(Kind kind) {
        if (kind == Kind.QR) {
            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        }
        if (kind != Kind.PC_CODE) throw new IllegalArgumentException("초대 종류 불일치");
        var value = new StringBuilder(14);
        for (int i = 0; i < 12; i++) {
            if (i == 4 || i == 8) value.append('-');
            value.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return value.toString();
    }

    static String normalize(Kind kind, String value) {
        if (kind == null || value == null || value.length() > 128) return null;
        if (kind == Kind.QR) {
            if (!value.matches("[A-Za-z0-9_-]{43}")) return null;
            try {
                byte[] decoded = Base64.getUrlDecoder().decode(value);
                return decoded.length == 32 && Base64.getUrlEncoder().withoutPadding().encodeToString(decoded)
                        .equals(value) ? value : null;
            } catch (IllegalArgumentException invalid) { return null; }
        }
        // ASCII 문자만 허용. I/L/O/U 및 Unicode 유사 문자 자동 변환 금지.
        if (!value.matches("[A-Za-z0-9 -]{1,128}")) return null;
        String normalized = value.replace("-", "").replace(" ", "").toUpperCase(Locale.ROOT);
        return normalized.matches("[0-9A-HJKMNP-TV-Z]{12}") ? normalized : null;
    }
}
