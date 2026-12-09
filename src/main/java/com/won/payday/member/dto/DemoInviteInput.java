package com.won.payday.member.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.won.payday.global.validation.RequestFields;
import com.won.payday.member.service.DemoInviteCredential.Kind;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.Set;

/** 서버는 kind/credential 외 고객 ID·기기 UUID 등 인증 주체를 받지 않는다. */
public record DemoInviteInput(@NotNull Kind kind,
        @NotNull @Size(min = 1, max = 128)
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY) String credential) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static DemoInviteInput fromJson(Map<String, Object> fields) {
        if (!RequestFields.exactly(fields, Set.of("kind", "credential"))
                || !(fields.get("kind") instanceof String kind)
                || !(fields.get("credential") instanceof String credential))
            throw new IllegalArgumentException("초대 입력 형식 오류");
        return new DemoInviteInput(Kind.valueOf(kind), credential);
    }

    @Override public String toString() { return "DemoInviteInput[REDACTED]"; }
}
