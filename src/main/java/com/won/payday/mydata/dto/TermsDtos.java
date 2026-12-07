package com.won.payday.mydata.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.validation.RequestFields;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 교육용 약관 문서와 고객별 현재 동의 상태. 내부 PK는 노출하지 않는다. */
public final class TermsDtos {
    private TermsDtos() {}
    public record Document(String documentId,String title,String version,String documentHash,
                           boolean required,List<String> scopes,Long validitySeconds,String body) {}
    public record Catalog(boolean enforced,List<Document> documents) {}
    public record ServiceGrant(@NotBlank @Size(max=128) String termsVersion,
                               @NotBlank @Pattern(regexp="[0-9a-f]{64}") String documentHash,
                               @NotNull Boolean accepted) {
        @JsonCreator(mode=JsonCreator.Mode.DELEGATING)
        public static ServiceGrant fromJson(Map<String,Object> values) {
            if(!RequestFields.exactly(values,Set.of("termsVersion","documentHash","accepted"))
                    || !(values.get("termsVersion") instanceof String version)
                    || !(values.get("documentHash") instanceof String hash)
                    || !(values.get("accepted") instanceof Boolean accepted))
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            return new ServiceGrant(version,hash,accepted);
        }
    }
    // 접수 시점의 의사표시. 현재 효력은 상태 조회 API에서만 확인한다.
    public record ServiceReceipt(String consentId,String termsVersion,String documentHash,
                                 boolean accepted,String recordedAt) {}
    public enum State { NOT_ACCEPTED, ACTIVE, REVOKED, EXPIRED, VERSION_CHANGED, PARTIAL, RECONSENT_REQUIRED, INVALID }
    public record ConsentStatus(String documentId,State state,boolean active,String consentId,
                                String termsVersion,String documentHash,String recordedAt,String expiresAt,List<String> scopes) {}
    public record Status(boolean enforced,boolean ready,List<ConsentStatus> consents) {}
}
