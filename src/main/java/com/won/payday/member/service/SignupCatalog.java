package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 검증된 배포 리소스만 사용한다. 고객 요청으로 SQL/시나리오/파일 경로를 받지 않는다. */
@Component
public class SignupCatalog {
    static final List<String> PERSONAS = List.of("P01", "P02", "P03", "P04", "P05");
    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final String OWNER_MARKER = "__SIGNUP_OWNER__";
    private final boolean enabled;
    private final int maxAccounts;
    private final Catalog catalog;

    public record Catalog(String version, String date, String sourceAsOf, boolean approved,
                          List<String> master, Map<String, List<String>> plans) {
        public Catalog {
            if (version == null || !version.matches("[A-Za-z0-9._-]{1,160}")
                    || date == null || sourceAsOf == null
                    || !LocalDate.parse(date).equals(OffsetDateTime.parse(sourceAsOf).atZoneSameInstant(KST).toLocalDate())
                    || master == null || master.isEmpty() || master.size() > 200
                    || plans == null || !plans.keySet().equals(Set.copyOf(PERSONAS))
                    || master.stream().anyMatch(s -> s == null || !s.startsWith("INSERT INTO pg_temp.signup_seed_ids SELECT ")
                        || s.contains(OWNER_MARKER))
                    || plans.values().stream().anyMatch(p -> p == null || p.isEmpty() || p.size() > 2000
                        || p.stream().anyMatch(s -> s == null || !s.startsWith("WITH inserted AS (INSERT INTO public.")))) {
                throw new IllegalArgumentException("회원가입 템플릿 형식 불일치");
            }
            master = List.copyOf(master);
            plans = plans.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                    Map.Entry::getKey, e -> List.copyOf(e.getValue())));
        }
        @Override public String toString() { return "SignupCatalog[REDACTED]"; }
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SignupCatalog(@Value("${app.signup.enabled:false}") boolean enabled,
                         @Value("${app.signup.max-accounts:0}") int maxAccounts) {
        this(enabled, maxAccounts, loadProduction());
    }

    SignupCatalog(boolean enabled, int maxAccounts, Catalog catalog) {
        this.enabled = enabled;
        this.maxAccounts = maxAccounts;
        this.catalog = catalog;
    }

    private static Catalog loadProduction() {
        try {
            return read("mock/signup/catalog.json");
        } catch (IOException | RuntimeException invalid) {
            // 미승인/손상된 리소스로 기존 로그인과 금융 서비스 기동까지 막지는 않는다.
            return null;
        }
    }

    static Catalog read(String resource) throws IOException {
        try (var input = new ClassPathResource(resource).getInputStream()) {
            return JsonMapper.builder().build().readValue(input, Catalog.class);
        }
    }

    Catalog requireApproved(OffsetDateTime now) {
        if (!enabled || maxAccounts < 1 || catalog == null || !catalog.approved() || now == null
                || !LocalDate.parse(catalog.date()).equals(now.atZoneSameInstant(KST).toLocalDate())
                || OffsetDateTime.parse(catalog.sourceAsOf()).isAfter(now)) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
        return catalog;
    }

    int maxAccounts() { return maxAccounts; }
}
