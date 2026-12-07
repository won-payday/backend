package com.won.payday.member.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.Function;
import java.util.zip.GZIPInputStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;

/** 오프라인에서 검산한 불변 합성 자료. 요청에서 날짜/파일 경로/SQL/승인 여부를 받지 않는다. */
@Slf4j
@Component
public class RollingSignupPack {
    static final String ROOT = "classpath:mock/signup/rolling/";
    static final LocalDate FIRST = LocalDate.parse("2026-12-08");
    static final LocalDate LAST = LocalDate.parse("2027-11-30");
    private static final int MANIFEST_LIMIT = 128 * 1024;
    private static final int COMPRESSED_LIMIT = 512 * 1024;
    private static final int CATALOG_LIMIT = 2 * 1024 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Function<String, Resource> resources;
    private final Manifest manifest;
    private final boolean requested;
    private SignupCatalog.Selection cached;

    public record Manifest(int format, String generator, boolean approved, Map<String, String> sha256) {
        public Manifest {
            if (format != 1 || !"rolling-v1".equals(generator) || sha256 == null
                    || sha256.size() != FIRST.datesUntil(LAST.plusDays(1)).count())
                throw new IllegalArgumentException("상시 가입 manifest 불일치");
            for (LocalDate day : FIRST.datesUntil(LAST.plusDays(1)).toList()) {
                String hash = sha256.get(day.toString());
                if (hash == null || !hash.matches("[a-f0-9]{64}"))
                    throw new IllegalArgumentException("상시 가입 manifest 날짜 불일치");
            }
            sha256 = Map.copyOf(sha256);
        }
        @Override public String toString() { return "RollingSignupManifest[REDACTED]"; }
    }

    @Autowired
    public RollingSignupPack(@Value("${app.signup.rolling-enabled:false}") boolean enabled, ResourceLoader loader) {
        this(enabled, loader::getResource);
    }

    RollingSignupPack(boolean enabled, Function<String, Resource> resources) {
        this.resources = resources;
        this.requested = enabled;
        Manifest loaded = null;
        if (enabled) {
            try (var in = resources.apply(ROOT + "manifest.json").getInputStream()) {
                Manifest candidate = JSON.readValue(bounded(in, MANIFEST_LIMIT), Manifest.class);
                if (candidate.approved()) loaded = candidate;
            } catch (IOException | RuntimeException invalid) {
                log.warn("ROLLING_SIGNUP_PACK_INVALID 상시 가입 자료 검증 실패: 상시 가입 비활성");
            }
        }
        this.manifest = loaded;
    }

    static RollingSignupPack disabled() { return new RollingSignupPack(false, (Function<String, Resource>) null); }

    boolean requested() { return requested; }
    boolean prepared() { return manifest != null; }

    synchronized SignupCatalog.Selection require(OffsetDateTime now) {
        if (manifest == null || now == null) throw unavailable();
        LocalDate date = now.atZoneSameInstant(SignupCatalog.KST).toLocalDate();
        String day = date.toString(), hash = manifest.sha256().get(day);
        if (hash == null) throw unavailable();
        if (cached != null && cached.catalog().date().equals(day)) return cached;
        cached = null;
        try {
            byte[] compressed;
            try (var in = resources.apply(ROOT + day + ".json.gz").getInputStream()) {
                compressed = bounded(in, COMPRESSED_LIMIT);
            }
            String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(compressed));
            if (!actual.equals(hash)) throw new IllegalArgumentException("상시 가입 자료 digest 불일치");
            SignupCatalog.Catalog catalog;
            try (var in = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
                catalog = JSON.readValue(bounded(in, CATALOG_LIMIT), SignupCatalog.Catalog.class);
            }
            if (catalog.approved() || !day.equals(catalog.date())
                    || !("rolling-signup-review-" + day).equals(catalog.version())
                    || !OffsetDateTime.parse(catalog.sourceAsOf()).isEqual(date.atStartOfDay(SignupCatalog.KST).toOffsetDateTime())
                    || OffsetDateTime.parse(catalog.sourceAsOf()).isAfter(now))
                throw new IllegalArgumentException("상시 가입 자료 날짜 불일치");
            cached = new SignupCatalog.Selection(catalog, SignupSqlGuard.rollingMasters(catalog));
            return cached;
        } catch (IOException | java.security.NoSuchAlgorithmException | RuntimeException invalid) {
            // 자료 손상·누락 시 해당 날짜의 가입만 실패. SQL/금융 원문은 로그에 남기지 않는다.
            log.warn("ROLLING_SIGNUP_DAY_INVALID 상시 가입 당일 자료 검증 실패");
            throw unavailable();
        }
    }

    private static byte[] bounded(InputStream in, int limit) throws IOException {
        byte[] data = in.readNBytes(limit + 1);
        if (data.length > limit) throw new IOException("상시 가입 자료 크기 초과");
        return data;
    }

    private static BusinessException unavailable() {
        return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
    }
}
