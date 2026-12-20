package com.xyzw.helper.exception;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.common.ErrorCode;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/** MVC 异常统一出口；客户端错误使用 4xx，未知异常使用 500，不回显底层异常和参数值。 */
@Hidden
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> onBusiness(BusinessException e) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(e.getErrorCode().getHttpStatus());
        if (e.getRetryAfterSeconds() >= 0) {
            builder.header(HttpHeaders.RETRY_AFTER, Long.toString(e.getRetryAfterSeconds()));
        }
        return builder.body(ApiResponse.fail(e.getErrorCode(), e.getMessage()));
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiResponse<Void>> onNoResource(Exception e) {
        return failure(ErrorCode.NOT_FOUND);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> onMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        HttpHeaders headers = new HttpHeaders();
        if (e.getSupportedHttpMethods() != null) {
            headers.setAllow(e.getSupportedHttpMethods());
        }
        return ResponseEntity.status(ErrorCode.METHOD_NOT_ALLOWED.getHttpStatus())
                .headers(headers).body(ApiResponse.fail(ErrorCode.METHOD_NOT_ALLOWED));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class, MissingRequestHeaderException.class,
            MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiResponse<Void>> onBadRequest(Exception e) {
        return failure(ErrorCode.BAD_REQUEST);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> onUnsupportedMediaType(HttpMediaTypeNotSupportedException e) {
        return failure(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<ApiResponse<Void>> onNotAcceptable(HttpMediaTypeNotAcceptableException e) {
        return ResponseEntity.status(ErrorCode.NOT_ACCEPTABLE.getHttpStatus())
                .contentType(MediaType.APPLICATION_JSON).body(ApiResponse.fail(ErrorCode.NOT_ACCEPTABLE));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> onValidation(MethodArgumentNotValidException e) {
        String detail = e.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .distinct().sorted().collect(Collectors.joining("; "));
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.getHttpStatus())
                .body(ApiResponse.fail(ErrorCode.VALIDATION_FAILED,
                        detail.isBlank() ? ErrorCode.VALIDATION_FAILED.getMessage() : detail));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiResponse<Void>> onMethodValidation(HandlerMethodValidationException e) {
        // 返回值约束失败是服务端实现错误，不能归因于客户端参数。
        return e.isForReturnValue() ? onAny(e) : failure(ErrorCode.VALIDATION_FAILED);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> onConstraintViolation(ConstraintViolationException e) {
        return failure(ErrorCode.VALIDATION_FAILED);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> onAny(Exception e) {
        log.error("unhandled exception", e);
        return failure(ErrorCode.INTERNAL_ERROR);
    }

    /**
     * 浏览器关闭页面/SSE 心跳写入遇到 Broken pipe 时，Servlet 容器会再次以异常通知派发；
     * 响应已不可用且重试无意义，留空返回表示已处理，避免 ERROR 日志与 JSON 写入异常。
     */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public void onClientDisconnected(AsyncRequestNotUsableException ignored) {
        log.debug("client disconnected before response completed");
    }

    private ResponseEntity<ApiResponse<Void>> failure(ErrorCode errorCode) {
        return ResponseEntity.status(errorCode.getHttpStatus()).body(ApiResponse.fail(errorCode));
    }
}
