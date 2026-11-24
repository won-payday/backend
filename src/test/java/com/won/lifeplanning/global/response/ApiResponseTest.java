package com.won.lifeplanning.global.response;

import static org.assertj.core.api.Assertions.assertThat;

import com.won.lifeplanning.global.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ApiResponseTest {

    @Test
    @DisplayName("성공 응답은 success=true, data를 담고 error는 비어 있다")
    void ok() {
        ApiResponse<String> response = ApiResponse.ok("hello");

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isEqualTo("hello");
        assertThat(response.error()).isNull();
    }

    @Test
    @DisplayName("실패 응답은 success=false, 에러 코드와 메시지를 담는다")
    void fail() {
        ApiResponse<Void> response = ApiResponse.fail(ErrorCode.INVALID_INPUT);

        assertThat(response.success()).isFalse();
        assertThat(response.data()).isNull();
        assertThat(response.error().code()).isEqualTo("COMMON_400");
        assertThat(response.error().message()).isEqualTo(ErrorCode.INVALID_INPUT.getMessage());
    }
}
