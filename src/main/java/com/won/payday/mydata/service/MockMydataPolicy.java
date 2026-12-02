package com.won.payday.mydata.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.mydata.dto.MydataDtos.Institution;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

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
    private final OffsetDateTime sourceAsOf;

    public MockMydataPolicy(@Value("${app.mydata.mock.enabled:false}") boolean enabled,
            @Value("${app.mydata.mock.terms-version:}") String termsVersion,
            @Value("${app.mydata.mock.consent-validity-seconds:0}") long validitySeconds,
            @Value("${app.mydata.mock.source-as-of:}") String sourceAsOf) {
        this.enabled = enabled;
        this.termsVersion = termsVersion;
        this.validitySeconds = validitySeconds;
        this.sourceAsOf = sourceAsOf.isBlank() ? null : OffsetDateTime.parse(sourceAsOf);
    }
    public void requireEnabled(OffsetDateTime now) {
        if (!enabled || termsVersion.isBlank() || termsVersion.length()>128 || validitySeconds<=0
                || validitySeconds>31_536_000L || sourceAsOf==null || sourceAsOf.isAfter(now)) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
    }
    public boolean enabled() { return enabled; }
    public String termsVersion() { return termsVersion; }
    public OffsetDateTime expiry(OffsetDateTime now) { return now.plusSeconds(validitySeconds); }
    public OffsetDateTime sourceAsOf() { return sourceAsOf; }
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
