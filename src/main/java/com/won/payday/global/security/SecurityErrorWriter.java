package com.won.payday.global.security;

import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

/** 필터에서 거절된 요청도 ControllerAdvice와 동일한 공통 형식으로 반환한다. */
final class SecurityErrorWriter {
    private final JsonMapper mapper = JsonMapper.builder().build();

    void write(HttpServletResponse response, ErrorCode code) throws IOException {
        response.setStatus(code.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (code.getStatus() == HttpStatus.UNAUTHORIZED) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        response.getWriter().write(mapper.writeValueAsString(ApiResponse.fail(code)));
    }
}
