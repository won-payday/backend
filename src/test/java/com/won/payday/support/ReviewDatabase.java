package com.won.payday.support;

public final class ReviewDatabase {
    private ReviewDatabase() {}

    public static String url() {
        String url = System.getenv("PAYDAY_JPA_TEST_DB_URL");
        int port = Integer.parseInt(System.getenv().getOrDefault("PAYDAY_JPA_TEST_DB_PORT", "5432"));
        if (port < 1 || port > 65535
                || !("jdbc:postgresql://localhost:" + port + "/payday_seed_review").equals(url)
                && !("jdbc:postgresql://127.0.0.1:" + port + "/payday_seed_review").equals(url)) {
            throw new IllegalStateException("로컬 격리 검증 DB만 허용합니다.");
        }
        return url;
    }
}
