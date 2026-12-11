package com.gamenews.common.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.auth.AccountSuspendedException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class ApiErrors {
    private static final Logger logger = LoggerFactory.getLogger(ApiErrors.class);

    public record ErrorBody(String code, String message, Map<String, String> fields,
                            @JsonInclude(JsonInclude.Include.NON_NULL) AccountSuspendedException.Suspension suspension) {
        public ErrorBody(String code, String message, Map<String, String> fields) { this(code, message, fields, null); }
    }

    @ExceptionHandler(AccountSuspendedException.class)
    ResponseEntity<ErrorBody> suspended(AccountSuspendedException error) {
        return ResponseEntity.status(403).body(suspensionBody(error));
    }

    static ErrorBody suspensionBody(AccountSuspendedException error) {
        return new ErrorBody("ACCOUNT_SUSPENDED", "정지된 계정입니다.", Map.of(), error.getSuspension());
    }

    public static void writeSuspension(ObjectMapper mapper, HttpServletResponse response, AccountSuspendedException error) throws IOException {
        response.setStatus(403);
        response.setContentType("application/json;charset=UTF-8");
        mapper.writeValue(response.getOutputStream(), suspensionBody(error));
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ErrorBody> api(ApiException e) {
        return ResponseEntity.status(e.status()).body(new ErrorBody(e.code(), e.getMessage(), Map.of()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorBody> validation(MethodArgumentNotValidException e) {
        var fields = new LinkedHashMap<String, String>();
        e.getBindingResult().getFieldErrors().forEach(error -> fields.putIfAbsent(error.getField(), error.getDefaultMessage()));
        return ResponseEntity.badRequest().body(new ErrorBody("VALIDATION_ERROR", "입력 내용을 확인해 주세요.", fields));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> malformed() {
        return ResponseEntity.badRequest().body(new ErrorBody("INVALID_REQUEST", "허용되지 않는 필드 또는 잘못된 요청 형식입니다.", Map.of()));
    }

    @ExceptionHandler({HandlerMethodValidationException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorBody> invalidParameter() {
        return ResponseEntity.badRequest().body(new ErrorBody("INVALID_PARAMETER", "페이지·개수·게임·검색어·글 번호를 확인해 주세요.", Map.of()));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ResponseEntity<ErrorBody> missingParameter(MissingServletRequestParameterException error) {
        return ResponseEntity.badRequest().body(new ErrorBody("INVALID_PARAMETER", "필수 요청 값을 확인해 주세요.",
            Map.of(error.getParameterName(), "필수 항목입니다.")));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorBody> unsupportedMethod(HttpRequestMethodNotSupportedException error) {
        var response = ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED);
        if (error.getSupportedHttpMethods() != null) {
            response.allow(error.getSupportedHttpMethods().toArray(HttpMethod[]::new));
        }
        return response.body(new ErrorBody("METHOD_NOT_ALLOWED", "지원하지 않는 요청 방식입니다.", Map.of()));
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    ResponseEntity<ErrorBody> resourceNotFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .body(new ErrorBody("NOT_FOUND", "요청한 주소를 찾을 수 없습니다.", Map.of()));
    }

    @ExceptionHandler({org.springframework.dao.OptimisticLockingFailureException.class,
        org.springframework.dao.PessimisticLockingFailureException.class})
    ResponseEntity<ErrorBody> conflict() {
        return ResponseEntity.status(409).body(new ErrorBody("STATE_CONFLICT", "다른 요청이 먼저 상태를 변경했습니다. 새로고침 후 다시 확인해 주세요.", Map.of()));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> unexpected(Exception error) {
        logger.error("처리되지 않은 API 오류", error);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(new ErrorBody("INTERNAL_ERROR", "서버에서 요청을 처리하지 못했습니다.", Map.of()));
    }

    public static void write(ObjectMapper mapper, HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        mapper.writeValue(response.getOutputStream(), new ErrorBody(code, message, Map.of()));
    }
}
