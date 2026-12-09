package com.won.payday.mydata.dto;

import com.won.payday.global.validation.RequestFields;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** REST DTO: 원천 Entity/비밀값/내부 PK를 응답에 직접 노출하지 않는다. */
public final class MydataDtos {
    private MydataDtos() {}

    public enum Institution {
        BANK("0010001"), CARD("MOCK:WOORI_CARD"), SECURITIES("MOCK:SECURITIES");
        private final String code;
        Institution(String code) { this.code = code; }
        public String code() { return code; }
    }

    public record Grant(@NotNull Institution institution,
                        @NotNull @Size(min=1, max=16) List<@NotBlank @Size(max=64) String> scopes,
                        @NotNull Boolean accepted, @NotBlank @Size(max=128) String termsVersion,
                        @JsonInclude(JsonInclude.Include.NON_NULL) @Pattern(regexp="[0-9a-f]{64}") String documentHash) {
        public Grant(Institution institution,List<String> scopes,Boolean accepted,String termsVersion) {
            this(institution,scopes,accepted,termsVersion,null);
        }
        @JsonCreator(mode=JsonCreator.Mode.DELEGATING)
        public static Grant fromJson(Map<String, Object> values) {
            if (!RequestFields.allowed(values, Set.of("institution","scopes","accepted","termsVersion"),
                    Set.of("institution","scopes","accepted","termsVersion","documentHash"))
                    || (values.containsKey("documentHash") && !(values.get("documentHash") instanceof String))
                    || !(values.get("institution") instanceof String name)
                    || !(values.get("accepted") instanceof Boolean accepted)
                    || !(values.get("termsVersion") instanceof String terms)) throw bad();
            try { return new Grant(Institution.valueOf(name), strings(values.get("scopes")), accepted, terms,
                    (String) values.get("documentHash")); }
            catch (IllegalArgumentException invalid) { throw bad(); }
        }
    }

    public record GrantResult(String consentId, Institution institution, boolean active,
                              List<String> scopes, String termsVersion, String expiresAt,
                              @JsonInclude(JsonInclude.Include.NON_NULL) String documentHash) {
        public GrantResult(String consentId,Institution institution,boolean active,List<String> scopes,
                           String termsVersion,String expiresAt) {
            this(consentId,institution,active,scopes,termsVersion,expiresAt,null);
        }
    }

    public record SyncInput(@NotNull @Size(min=3,max=3) List<@NotBlank @Size(max=128) String> consentIds,
                            @Size(min=1,max=128) String retryOfSyncId,
                            @Size(min=1,max=32) List<@NotBlank @Size(max=128) String> retryScopes) {
        @JsonCreator(mode=JsonCreator.Mode.DELEGATING)
        public static SyncInput fromJson(Map<String, Object> values) {
            if (values == null || !values.containsKey("consentIds")
                    || !Set.of("consentIds","retryOfSyncId","retryScopes").containsAll(values.keySet())) throw bad();
            boolean retry = values.containsKey("retryOfSyncId");
            if (retry != values.containsKey("retryScopes")) throw bad();
            if (retry && !(values.get("retryOfSyncId") instanceof String)) throw bad();
            return new SyncInput(strings(values.get("consentIds")), (String) values.get("retryOfSyncId"),
                    retry ? strings(values.get("retryScopes")) : null);
        }
    }

    public enum Status { SUCCESS, EMPTY, PARTIAL, FAILED, NOT_CONNECTED, UNKNOWN }
    public enum State { QUEUED, RUNNING, COMPLETED, PARTIAL, FAILED }
    public record ScopeResult(String scope, Status status, String asOf, Integer itemCount,
                              boolean allPagesFetched, String warning) {}
    public record Sync(String syncId, State state, List<ScopeResult> scopes) {}
    public record Receipt<T>(T data, boolean replay) {}

    public record Account(String accountRef, String label, String maskedNumber, Institution institution,
                          String kind, Long balanceKrw, Long withdrawableKrw, String asOf,
                          boolean isSalaryAccount, boolean isLivingAccount, String certainty,
                          Integer riskGrade, String gradeSource, Maturity maturity) {
        public Account(String accountRef, String label, String maskedNumber, Institution institution,
                       String kind, Long balanceKrw, Long withdrawableKrw, String asOf,
                       boolean isSalaryAccount, boolean isLivingAccount, String certainty,
                       Integer riskGrade, String gradeSource) {
            this(accountRef, label, maskedNumber, institution, kind, balanceKrw, withdrawableKrw, asOf,
                    isSalaryAccount, isLivingAccount, certainty, riskGrade, gradeSource, null);
        }
    }
    /** 계약 만기일과 확인된 가용 지급일/금액은 별개. 미확인 금액은 null. */
    public record Maturity(String date, Long amount, String payoutDate) {}
    public record Holding(String holdingRef, String accountRef, String label, String currency,
                          Long valuationKrw, Integer internalScore, Integer riskGrade, Integer officialRiskGrade,
                          String gradeSource, String classification, BigDecimal pastReturn, String asOf) {}
    public record AssetGroup(String kind, Long amountKrw, BigDecimal ratio) {}
    public record AssetDistribution(int score, long amountKrw) {}
    /** 고객 확인 전 임시 추천. 불확실한 회사/급여일은 null. */
    public record PayrollRecommendation(String salaryAccountRef, String employer, Integer payday, int sampleCount) {}
    public record Assets(List<Account> accounts, List<Holding> holdings, List<AssetGroup> groups,
                         Long financialAssetsKrw, Long debtKrw, Long netAssetsKrw,
                         BigDecimal currentScore, Long classifiedKrw, Long unclassifiedKrw, Long excludedKrw,
                         List<AssetDistribution> scoreDistribution, String scorePolicyVersion,
                         List<ScopeResult> scopes, String asOf, PayrollRecommendation payrollRecommendation) {
        public Assets(List<Account> accounts, List<Holding> holdings, List<AssetGroup> groups,
                      Long financialAssetsKrw, Long debtKrw, Long netAssetsKrw,
                      BigDecimal currentScore, Long classifiedKrw, Long unclassifiedKrw, Long excludedKrw,
                      List<AssetDistribution> scoreDistribution, String scorePolicyVersion,
                      List<ScopeResult> scopes, String asOf) {
            this(accounts,holdings,groups,financialAssetsKrw,debtKrw,netAssetsKrw,currentScore,classifiedKrw,
                    unclassifiedKrw,excludedKrw,scoreDistribution,scorePolicyVersion,scopes,asOf,null);
        }
    }

    private static List<String> strings(Object value) {
        if (!(value instanceof List<?> list) || list.stream().anyMatch(x -> !(x instanceof String))) throw bad();
        return list.stream().map(String.class::cast).toList();
    }
    private static BusinessException bad() { return new BusinessException(ErrorCode.INVALID_INPUT); }
}
