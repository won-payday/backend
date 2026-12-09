package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.LinkedHashMap;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import lombok.extern.slf4j.Slf4j;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 검증된 배포 리소스만 사용한다. 고객 요청으로 SQL/시나리오/파일 경로를 받지 않는다. */
@Slf4j
@Component
public class SignupCatalog {
    static final List<String> PERSONAS = List.of("P01", "P02", "P03", "P04", "P05");
    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final String OWNER_MARKER = "__SIGNUP_OWNER__";
    private final boolean enabled;
    private final int maxAccounts;
    private final Map<LocalDate, Catalog> catalogs;
    private final RollingSignupPack rolling;
    private final boolean studentPreCredit;
    private final StudentPreCreditCatalog studentCatalog;

    record Selection(Catalog catalog, SignupSqlGuard.RollingMasters rollingMasters) {
        @Override public String toString() { return "SignupSelection[REDACTED]"; }
    }

    public record Catalog(String version, String date, String sourceAsOf, boolean approved,
                          List<String> master, Map<String, List<String>> plans) {
        public Catalog {
            if (version == null || !version.matches("[A-Za-z0-9._-]{1,160}")
                    || (approved && (version.startsWith("rolling-signup-review-") || version.contains("-pre-credit-")))
                    || date == null || sourceAsOf == null
                    || !LocalDate.parse(date).equals(OffsetDateTime.parse(sourceAsOf).atZoneSameInstant(KST).toLocalDate())
                    || master == null || master.isEmpty() || master.size() > 200
                    || plans == null || !plans.keySet().equals(Set.copyOf(PERSONAS))
                    || plans.values().stream().anyMatch(p -> p == null || p.isEmpty() || p.size() > 2000)) {
                throw new IllegalArgumentException("회원가입 템플릿 형식 불일치");
            }
            SignupSqlGuard.validate(master, plans);
            master = List.copyOf(master);
            plans = plans.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                    Map.Entry::getKey, e -> List.copyOf(e.getValue())));
        }
        @Override public String toString() { return "SignupCatalog[REDACTED]"; }
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SignupCatalog(@Value("${app.signup.enabled:false}") boolean enabled,
                         @Value("${app.signup.max-accounts:0}") int maxAccounts, RollingSignupPack rolling,
                         @Value("${app.signup.student-pre-credit-enabled:false}") boolean studentPreCredit,
                         @Value("${app.signup.student-pre-credit-file:}") String studentFile,
                         @Value("${app.signup.student-pre-credit-digest:}") String studentDigest,
                         @Value("${app.signup.student-pre-credit-date:}") String studentDate) {
        this(enabled, maxAccounts, loadProduction(), rolling, studentPreCredit,
                loadStudent(studentPreCredit,studentFile,studentDigest,studentDate));
    }

    public SignupCatalog(boolean enabled,int maxAccounts,RollingSignupPack rolling) {
        this(enabled,maxAccounts,loadProduction(),rolling);
    }

    static StudentPreCreditCatalog loadStudent(boolean enabled,String file,String digest,String date) {
        if(!enabled)return null;
        try {
            // 세 외부 설정이 모두 비어 있을 때만 학생 전용 내장 manifest를 사용한다.
            // 하나라도 명시되면 기존 외부 파일 계약을 완전하게 충족해야 한다.
            if(file.isEmpty()&&digest.isEmpty()&&date.isEmpty())return StudentPreCreditCatalog.readBundled();
            if(file.isBlank()||digest.isBlank()||date.isBlank())
                throw new IllegalArgumentException("학생 외부 자료 설정 불완전");
            return StudentPreCreditCatalog.read(java.nio.file.Path.of(file),digest,LocalDate.parse(date));
        } catch(RuntimeException invalid) { log.warn("STUDENT_PRE_CREDIT_CATALOG_INVALID"); return null; }
    }

    SignupCatalog(boolean enabled, int maxAccounts, Catalog catalog) {
        this(enabled, maxAccounts, catalog == null ? Map.of() : Map.of(LocalDate.parse(catalog.date()), catalog));
    }

    SignupCatalog(boolean enabled, int maxAccounts, Map<LocalDate, Catalog> catalogs) {
        this(enabled, maxAccounts, catalogs, RollingSignupPack.disabled());
    }

    SignupCatalog(boolean enabled, int maxAccounts, Map<LocalDate, Catalog> catalogs, RollingSignupPack rolling) {
        this(enabled,maxAccounts,catalogs,rolling,false,null);
    }

    private SignupCatalog(boolean enabled,int maxAccounts,Map<LocalDate,Catalog> catalogs,RollingSignupPack rolling,
                          boolean studentPreCredit,StudentPreCreditCatalog studentCatalog) {
        this.studentPreCredit=studentPreCredit;this.studentCatalog=studentCatalog;
        this.enabled = enabled;
        this.rolling = java.util.Objects.requireNonNull(rolling);
        this.maxAccounts = maxAccounts;
        this.catalogs = Map.copyOf(catalogs);
        this.catalogs.forEach((date, catalog) -> {
            if (!date.equals(LocalDate.parse(catalog.date()))) throw new IllegalArgumentException("가입 자료 날짜 불일치");
        });
    }

    private static Map<LocalDate, Catalog> loadProduction() {
        return loadProduction(new PathMatchingResourcePatternResolver());
    }

    // 리소스 탐색 실패/손상 검증을 실제 로딩 경계에서 회귀 테스트한다.
    static Map<LocalDate, Catalog> loadProduction(ResourcePatternResolver resolver) {
        try {
            Map<LocalDate, Catalog> loaded = new LinkedHashMap<>();
            Catalog baseline;
            try (var input = resolver.getResource("classpath:mock/signup/catalog.json").getInputStream()) {
                baseline = JsonMapper.builder().build().readValue(input, Catalog.class);
            }
            loaded.put(LocalDate.parse(baseline.date()), baseline);
            var resources = resolver.getResources("classpath*:mock/signup/dates/*.json");
            if (resources.length > 31) throw new IllegalArgumentException("가입 자료 개수 초과");
            for (var resource : resources) {
                Catalog daily;
                try (var input = resource.getInputStream()) {
                    daily = JsonMapper.builder().build().readValue(input, Catalog.class);
                }
                LocalDate date = LocalDate.parse(daily.date());
                if (!(daily.date() + ".json").equals(resource.getFilename()) || loaded.putIfAbsent(date, daily) != null) {
                    throw new IllegalArgumentException("가입 자료 날짜 불일치 또는 중복");
                }
            }
            return Map.copyOf(loaded);
        } catch (IOException | RuntimeException invalid) {
            // 하나라도 손상되면 가입 전체를 닫고 기존 로그인과 금융 서비스는 유지한다.
            // 예외 상세·리소스 경로·SQL·금융 원문은 운영 로그에 전달하지 않는다.
            log.warn("SIGNUP_CATALOG_INVALID 가입 자료 검증 실패: 가입 비활성");
            return Map.of();
        }
    }

    static Catalog read(String resource) throws IOException {
        try (var input = new ClassPathResource(resource).getInputStream()) {
            return JsonMapper.builder().build().readValue(input, Catalog.class);
        }
    }

    void requirePrepared() {
        if (!enabled || maxAccounts < 1 || catalogs.isEmpty()
                || (rolling.requested() ? !rolling.prepared() : catalogs.values().stream().noneMatch(Catalog::approved))) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
    }

    Catalog requireApproved(OffsetDateTime now) {
        Catalog catalog = now == null ? null : catalogs.get(now.atZoneSameInstant(KST).toLocalDate());
        if (!enabled || maxAccounts < 1 || catalog == null || !catalog.approved()
                || OffsetDateTime.parse(catalog.sourceAsOf()).isAfter(now)) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
        return catalog;
    }

    Selection requireSelection(OffsetDateTime now) {
        requirePrepared();
        if (now == null) throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        // 명시적으로 선택한 자료 계열만 사용한다. 고정 경로는 기본값으로 유지하며
        // rolling 자료 누락/손상 시 다른 날짜나 고정 자료로 우회하지 않는다.
        if (rolling.requested()) return rolling.require(now);
        return new Selection(requireApproved(now), null);
    }

    void requireStudentPrepared() {
        if(!studentPreCredit){requirePrepared();return;}
        if(!enabled||maxAccounts<1||studentCatalog==null)throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
    }

    Selection requireStudentSelection(OffsetDateTime now) {
        requireStudentPrepared();
        return studentPreCredit?studentCatalog.require(now):requireSelection(now);
    }

    int maxAccounts() { return maxAccounts; }
}
