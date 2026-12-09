package com.won.payday.member.dto;

import com.won.payday.global.validation.RequestFields;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.Set;

/** OpenAPI LoginInput: 이메일/추가 고객 ID를 받지 않는다. */
public record LoginInput(
        @NotNull @Pattern(regexp = "^[A-Z0-9]{1,10}$")
        @Schema(pattern = "^[A-Z0-9]{1,10}$", description = "대문자 영문·숫자 1~10자. 서버 자동 변환 없음.") String loginId,
        @NotNull @Size(min = 1, max = 128)
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY) String password) {

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static LoginInput fromJson(Map<String, Object> fields) {
        // 숫자/boolean을 문자열로 자동 변환하거나 미지의 필드를 묵인하지 않는다.
        if (!RequestFields.exactly(fields, Set.of("loginId", "password"))
                || !(fields.get("loginId") instanceof String id)
                || !(fields.get("password") instanceof String raw)) {
            throw new IllegalArgumentException("로그인 입력 형식 오류");
        }
        return new LoginInput(id, raw);
    }

    @Override public String toString() { return "LoginInput[REDACTED]"; }
}
