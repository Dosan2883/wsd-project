package com.gamenews.common.api;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import static org.assertj.core.api.Assertions.assertThat;

class ApiErrorsTest {
    private final ApiErrors errors = new ApiErrors();

    @Test
    void missingRequestParameterUsesStandardErrorBody() {
        var response = errors.missingParameter(new MissingServletRequestParameterException("country", "String"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo(new ApiErrors.ErrorBody(
            "INVALID_PARAMETER", "필수 요청 값을 확인해 주세요.", Map.of("country", "필수 항목입니다.")));
    }

    @Test
    void unsupportedMethodUsesStandardErrorBody() {
        var response = errors.unsupportedMethod(new HttpRequestMethodNotSupportedException("PATCH", List.of("GET")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getHeaders().getAllow()).containsExactly(org.springframework.http.HttpMethod.GET);
        assertThat(response.getBody()).isEqualTo(new ApiErrors.ErrorBody(
            "METHOD_NOT_ALLOWED", "지원하지 않는 요청 방식입니다.", Map.of()));
    }

    @Test
    void unexpectedErrorsReturnGenericMessageWithoutDetails() {
        var response = errors.unexpected(new IllegalStateException("private details"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isEqualTo(new ApiErrors.ErrorBody(
            "INTERNAL_ERROR", "서버에서 요청을 처리하지 못했습니다.", Map.of()));
    }
}
