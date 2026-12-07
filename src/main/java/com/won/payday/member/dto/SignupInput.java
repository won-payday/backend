package com.won.payday.member.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.won.payday.global.validation.RequestFields;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.Set;

/** 모의 체험 회원가입 전용 입력. 시나리오·금융정보·고객 ID는 받지 않는다. */
public record SignupInput(
        @NotBlank @Pattern(regexp = "^[A-Z0-9]{1,10}$") String loginId,
        @NotBlank @Size(min = 8, max = 72)
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY) String password,
        @NotBlank @Size(max = 100) String name) {

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static SignupInput fromJson(Map<String, Object> fields) {
        if (!RequestFields.exactly(fields, Set.of("loginId", "password", "name"))
                || !(fields.get("loginId") instanceof String id)
                || !(fields.get("password") instanceof String raw)
                || !(fields.get("name") instanceof String name)) {
            throw new IllegalArgumentException("회원가입 입력 형식 오류");
        }
        return new SignupInput(id, raw, name);
    }

    @Override public String toString() { return "SignupInput[REDACTED]"; }
}
