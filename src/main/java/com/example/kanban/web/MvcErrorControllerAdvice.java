package com.example.kanban.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.core.JacksonException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spring MVC 側で発生する例外を {@code ProblemDetail} + {@code code} へ変換する（詳細設計 5.3）。
 *
 * <p>{@link ApiErrorControllerAdvice} より先に評価される（{@code @Order}）。ドメイン例外はここでは扱わない。
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MvcErrorControllerAdvice {

    /** DTO の Jakarta Validation 失敗（4.3）。400 {@code VALIDATION} + {@code properties.fieldErrors[]}。 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleMethodArgumentNotValid(MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<Map<String, Object>> fieldErrors = new ArrayList<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("field", fieldError.getField());
            entry.put("message",
                    fieldError.getDefaultMessage() == null ? "invalid value" : fieldError.getDefaultMessage());
            fieldErrors.add(entry);
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("fieldErrors", fieldErrors);
        return ProblemDetails.of(HttpStatus.BAD_REQUEST, RestErrorCodes.VALIDATION, "Validation failed",
                "request body did not pass validation", request, properties);
    }

    /** メソッド引数（@Valid を付けた record の components 等）の検証失敗。400 {@code VALIDATION}。 */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ProblemDetail handleHandlerMethodValidation(HandlerMethodValidationException ex, HttpServletRequest request) {
        List<Map<String, Object>> fieldErrors = new ArrayList<>();
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            String field = parameterName(result);
            for (MessageSourceResolvable error : result.getResolvableErrors()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("field", field);
                entry.put("message",
                        error.getDefaultMessage() == null ? "invalid value" : error.getDefaultMessage());
                fieldErrors.add(entry);
            }
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        if (!fieldErrors.isEmpty()) {
            properties.put("fieldErrors", fieldErrors);
        } else {
            properties.put("rejected", String.valueOf(request.getRequestURI()));
        }
        return ProblemDetails.of(HttpStatus.BAD_REQUEST, RestErrorCodes.VALIDATION, "Validation failed",
                "request parameters did not pass validation", request, properties);
    }

    private static String parameterName(ParameterValidationResult result) {
        String name = result.getMethodParameter().getParameterName();
        return name == null || name.isBlank() ? "value" : name;
    }

    /** JSON として読めない / 要求された型と合わない。400 {@code VALIDATION}（読めた範囲は fieldErrors に寄せる）。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleNotReadable(HttpMessageNotReadableException ex, HttpServletRequest request) {
        // chunked転送では PayloadSizeLimitFilter の上限超過がボディ読み取り中に発生し、
        // Spring が HttpMessageNotReadableException へラップする。413 として正しく返す（NF4）。
        PayloadTooLargeException tooLarge = findPayloadTooLarge(ex);
        if (tooLarge != null) {
            return handlePayloadTooLarge(tooLarge, request);
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        List<Map<String, Object>> fieldErrors = bindingFieldErrors(ex);
        if (!fieldErrors.isEmpty()) {
            properties.put("fieldErrors", fieldErrors);
        }
        return ProblemDetails.of(HttpStatus.BAD_REQUEST, RestErrorCodes.VALIDATION, "Bad Request",
                "malformed request body", request, properties);
    }

    /** 例外チェーンから上限超過を探す（ラップされたケース対策）。 */
    private static PayloadTooLargeException findPayloadTooLarge(Throwable ex) {
        Throwable current = ex;
        for (int depth = 0; current != null && depth < 10; depth++) {
            if (current instanceof PayloadTooLargeException tooLarge) {
                return tooLarge;
            }
            current = current.getCause();
        }
        return null;
    }

    /** Jackson が特定できたプロパティ名と理由を {@code fieldErrors[]} へ寄せる（SPA で該当欄を光らせるため）。 */
    private static List<Map<String, Object>> bindingFieldErrors(HttpMessageNotReadableException ex) {
        List<Map<String, Object>> fieldErrors = new ArrayList<>();
        if (!(ex.getCause() instanceof JacksonException jacksonException)) {
            return fieldErrors;
        }
        String message = firstLine(jacksonException.getMessage());
        for (JacksonException.Reference reference : jacksonException.getPath()) {
            String field = reference.getPropertyName();
            if (field == null) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("field", field);
            entry.put("message", message);
            fieldErrors.add(entry);
        }
        return fieldErrors;
    }

    private static String firstLine(String raw) {
        if (raw == null) {
            return "invalid value";
        }
        int newline = raw.indexOf('\n');
        return newline < 0 ? raw : raw.substring(0, newline);
    }

    /** パスパラメータ・クエリパラメータの型不一致や必須パラメータ欠落。400 {@code VALIDATION}。 */
    @ExceptionHandler({TypeMismatchException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class})
    public ProblemDetail handleTypeMismatch(Exception ex, HttpServletRequest request) {
        return ProblemDetails.of(HttpStatus.BAD_REQUEST, RestErrorCodes.VALIDATION, "Bad Request",
                ex.getMessage(), request);
    }
    /** サポート外の HTTP メソッド（5.1: 405）。{@code Allow} ヘッダも返す。 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ProblemDetail> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                                                 HttpServletRequest request) {
        Map<String, Object> properties = new LinkedHashMap<>();
        String[] supported = ex.getSupportedMethods();
        properties.put("supportedMethods", supported == null ? List.of() : Arrays.asList(supported));
        ProblemDetail body = ProblemDetails.of(HttpStatus.METHOD_NOT_ALLOWED, RestErrorCodes.METHOD_NOT_ALLOWED,
                "Method Not Allowed", ex.getMethod() + " is not supported for " + request.getRequestURI(),
                request, properties);
        HttpHeaders headers = new HttpHeaders();
        if (supported != null) {
            for (String method : supported) {
                headers.add(HttpHeaders.ALLOW, method);
            }
        }
        return new ResponseEntity<>(body, headers, HttpStatus.METHOD_NOT_ALLOWED);
    }

    /** サポート外の Content-Type。415 {@code UNSUPPORTED_MEDIA_TYPE}。 */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ProblemDetail handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex, HttpServletRequest request) {
        return ProblemDetails.of(HttpStatus.UNSUPPORTED_MEDIA_TYPE, RestErrorCodes.UNSUPPORTED_MEDIA_TYPE,
                "Unsupported Media Type", "expected application/json", request);
    }

    /** multipart 上限超過（NF4）。413 {@code PAYLOAD_TOO_LARGE}。 */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ProblemDetail handleMaxUploadSize(MaxUploadSizeExceededException ex, HttpServletRequest request) {
        return ProblemDetails.of(HttpStatus.CONTENT_TOO_LARGE, RestErrorCodes.PAYLOAD_TOO_LARGE,
                "Payload Too Large", "upload exceeds the configured limit", request);
    }

    /** 静的リソース・API の 404（SPA 配信時の未解決パスも含む）。 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ProblemDetail handleNoResourceFound(NoResourceFoundException ex, HttpServletRequest request) {
        return ProblemDetails.of(HttpStatus.NOT_FOUND, RestErrorCodes.NOT_FOUND, "Not Found",
                "no resource for " + request.getRequestURI(), request);
    }

    /** リクエストボディ上限超過（NF4）。413 {@code PAYLOAD_TOO_LARGE}。 */
    @ExceptionHandler(PayloadTooLargeException.class)
    public ProblemDetail handlePayloadTooLarge(PayloadTooLargeException ex, HttpServletRequest request) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("maxBytes", ex.maxBytes());
        return ProblemDetails.of(HttpStatus.CONTENT_TOO_LARGE, RestErrorCodes.PAYLOAD_TOO_LARGE,
                "Payload Too Large", ex.getMessage(), request, properties);
    }

    /** MVC がステータスを持っている例外（404 / 406 など）の保険。コードだけ付与する。 */
    @ExceptionHandler(ErrorResponseException.class)
    public ProblemDetail handleErrorResponse(ErrorResponseException ex, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        ProblemDetail body = ex.getBody();
        String detail = body.getDetail() == null ? status.getReasonPhrase() : body.getDetail();
        String title = body.getTitle() == null ? status.getReasonPhrase() : body.getTitle();
        Map<String, Object> properties = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : body.getProperties().entrySet()) {
            if (!"code".equals(entry.getKey()) && !"properties".equals(entry.getKey())) {
                properties.put(entry.getKey(), entry.getValue());
            }
        }
        return ProblemDetails.of(status, codeFor(status), title, detail, request, properties);
    }

    /** MVC が既にステータスを持っている例外（保険）。 */
    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail handleResponseStatus(ResponseStatusException ex, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        String reason = ex.getReason() == null ? status.getReasonPhrase() : ex.getReason();
        return ProblemDetails.of(status, codeFor(status), status.getReasonPhrase(), reason, request);
    }

    private static String codeFor(HttpStatus status) {
        return switch (status) {
            case NOT_FOUND -> RestErrorCodes.NOT_FOUND;
            case METHOD_NOT_ALLOWED -> RestErrorCodes.METHOD_NOT_ALLOWED;
            case CONTENT_TOO_LARGE -> RestErrorCodes.PAYLOAD_TOO_LARGE;
            case UNSUPPORTED_MEDIA_TYPE -> RestErrorCodes.UNSUPPORTED_MEDIA_TYPE;
            default -> status.is5xxServerError() ? RestErrorCodes.INTERNAL : RestErrorCodes.VALIDATION;
        };
    }
}

