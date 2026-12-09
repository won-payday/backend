package com.won.payday.mydata.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.mydata.dto.MydataDtos.Institution;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;

/** 모의 시연 정책 검토안. 명시적으로 확인된 설정 없이는 활성화하지 않는다. */
@Component
public class MockMydataPolicy {
    public enum Scope {
        BANK_ACCOUNT(Institution.BANK,"ACCOUNT","ACCOUNT","BANK-001"),
        BANK_SAVINGS(Institution.BANK,"ACCOUNT","SAVINGS","BANK-002"),
        BANK_DETAIL(Institution.BANK,"ACCOUNT","ACCOUNT_DETAIL","BANK-003"),
        BANK_TRANSACTION(Institution.BANK,"TRANSACTION","TRANSACTION","BANK-004"),
        BANK_LOAN(Institution.BANK,"LOAN","LOAN","BANK-008"),
        BANK_LOAN_DETAIL(Institution.BANK,"LOAN","LOAN_DETAIL","BANK-009"),
        BANK_LOAN_TRANSACTION(Institution.BANK,"LOAN","LOAN_TRANSACTION","BANK-010"),
        BANK_AUTO_TRANSFER(Institution.BANK,"TRANSACTION","AUTO_TRANSFER","BANK-014"),
        CARD_BILL(Institution.CARD,"BILL","BILL","CARD-004"),
        CARD_BILL_DETAIL(Institution.CARD,"BILL","BILL_DETAIL","CARD-005"),
        CARD_TRANSACTION(Institution.CARD,"TRANSACTION","TRANSACTION","WOORICARD"),
        SEC_ACCOUNT(Institution.SECURITIES,"ACCOUNT","ACCOUNT","SEC-001"),
        SEC_DETAIL(Institution.SECURITIES,"ACCOUNT","ACCOUNT_DETAIL","SEC-002"),
        SEC_TRANSACTION(Institution.SECURITIES,"TRANSACTION","TRANSACTION","SEC-003"),
        SEC_HOLDING(Institution.SECURITIES,"HOLDING","HOLDING","SEC-004");

        public final Institution institution;
        public final String grant;
        public final String endpoint;
        public final String key;
        Scope(Institution institution, String grant, String key, String endpoint) {
            this.institution = institution; this.grant = grant; this.key = institution.name()+":"+key; this.endpoint = endpoint;
        }
        public static Scope byKey(String key) {
            return Arrays.stream(values()).filter(s -> s.key.equals(key)).findFirst()
                    .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_SCOPE));
        }
        public String sourceSystem() { return this == CARD_TRANSACTION ? "MOCK_WOORI_CARD" : "MOCK_MYDATA"; }
    }

    private final boolean enabled;
    private final String termsVersion;
    private final long validitySeconds;
    private final JdbcTemplate jdbc;

    public MockMydataPolicy(@Value("${app.mydata.mock.enabled:false}") boolean enabled,
            @Value("${app.mydata.mock.terms-version:}") String termsVersion,
            @Value("${app.mydata.mock.consent-validity-seconds:0}") long validitySeconds,
            JdbcTemplate jdbc) {
        this.enabled = enabled;
        this.termsVersion = termsVersion;
        this.validitySeconds = validitySeconds;
        this.jdbc = jdbc;
    }
    /** 초기 Seed 검증 전용. 모의 실행 후 고객별 원천 시각이 달라지면 정상 운영 DB라도 거절한다. */
    public OffsetDateTime requireEnabled(OffsetDateTime now) { return sourceTime(null,now); }

    /**
     * 업무에서는 해당 고객의 승인된 모의 원천 세대만 확인한다. 고객 내부의 혼합/미래/누락 기준시각은 거절한다.
     * 실패/미연결 증빙의 data_as_of=null은 허용하고, 개별 성공/건수 검증은 Replay에서 유지한다.
     * 고객 간 시각 차이는 #92의 검증된 모의 실행 이후 정상이다. 실제 업무 시계로 원천 시각을 대체하지 않는다.
     */
    public OffsetDateTime requireEnabled(long owner,OffsetDateTime now) { return sourceTime(owner,now); }

    private OffsetDateTime sourceTime(Long owner,OffsetDateTime now) {
        if (!enabled || termsVersion.isBlank() || termsVersion.length()>128 || validitySeconds<=0
                || validitySeconds>31_536_000L || now==null) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
        String sql="""
                SELECT min(data_as_of) AS source_as_of
                FROM finance_sync
                WHERE source_system IN ('MOCK_MYDATA','MOCK_WOORI_CARD')
                  AND scope_key ~ '^P0[1-5]:MOCK_(AGGREGATED|SAVINGS_HISTORY)$'
                """+(owner==null?"":" AND user_id=? ")+"""
                HAVING count(data_as_of)>0 AND count(DISTINCT requested_at)=1
                   AND count(*) FILTER (WHERE data_as_of IS NOT NULL AND data_as_of<>requested_at)=0
                """;
        var dates=owner==null?jdbc.query(sql,(rs,n)->rs.getObject("source_as_of",OffsetDateTime.class)):
                jdbc.query(sql,(rs,n)->rs.getObject("source_as_of",OffsetDateTime.class),owner);
        if(dates.size()!=1 || dates.getFirst()==null || dates.getFirst().isAfter(now))
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        return dates.getFirst().atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
    public boolean enabled() { return enabled; }
    public String termsVersion() { return termsVersion; }
    public long validitySeconds() { return validitySeconds; }
    public OffsetDateTime expiry(OffsetDateTime now) { return now.plusSeconds(validitySeconds); }
    public Set<String> required(Institution institution) {
        Set<String> required = new java.util.HashSet<>(Arrays.stream(Scope.values())
                .filter(s -> s.institution == institution).map(s -> s.grant).collect(Collectors.toSet()));
        // WOORICARD 원천에는 카드 목록과 사용 건이 함께 있으므로 두 범위가 필요하다.
        if (institution == Institution.CARD) required.add("ACCOUNT");
        return Set.copyOf(required);
    }
    public List<String> validateGrant(Institution institution, List<String> scopes, String terms) {
        if (institution==null || scopes==null || scopes.isEmpty() || scopes.stream().anyMatch(s -> s==null || s.isBlank())
                || scopes.stream().distinct().count()!=scopes.size() || !required(institution).containsAll(scopes)
                || !termsVersion.equals(terms)) throw new BusinessException(ErrorCode.INVALID_SCOPE);
        return scopes.stream().sorted().toList();
    }
}
