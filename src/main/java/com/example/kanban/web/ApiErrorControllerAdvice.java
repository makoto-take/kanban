package com.example.kanban.web;

import com.example.kanban.domain.exception.ColumnNotEmptyException;
import com.example.kanban.domain.exception.DuplicateColumnException;
import com.example.kanban.domain.exception.LastColumnException;
import com.example.kanban.domain.exception.NotFoundException;
import com.example.kanban.domain.exception.OptimisticConflictException;
import com.example.kanban.domain.exception.ValidationException;
import com.example.kanban.domain.exception.WipLimitException;
import com.example.kanban.persistence.PersistenceException;
import com.example.kanban.redmine.RedmineNotConfiguredException;
import com.example.kanban.redmine.RedmineUnauthorizedException;
import com.example.kanban.redmine.RedmineUnavailableException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ドメイン例外を RFC 7807 {@code ProblemDetail} + {@code code} へ変換する（詳細設計 5.3 / F10）。
 *
 * <p>MVC 標準例外（400 / 405 / 404 など）は {@link MvcErrorControllerAdvice} が担当する。
 * 分離した理由は、{@code ResponseEntityExceptionHandler} の継承が必要になる側と
 * 不要な側で依存が分かれるため（テストしやすさも向上する）。
 */
@RestControllerAdvice
public class ApiErrorControllerAdvice {

    private static final Logger log = LoggerFactory.getLogger(ApiErrorControllerAdvice.class);

    /** ドメイン検証の失敗。400 {@code VALIDATION}。 */
    @ExceptionHandler(ValidationException.class)
    public ProblemDetail handleValidation(ValidationException ex, HttpServletRequest request) {
        return ProblemDetails.of(HttpStatus.BAD_REQUEST, RestErrorCodes.VALIDATION, "Validation failed",
                ex.getMessage(), request);
    }

    /** 存在しない cardId / columnId。404 {@code NOT_FOUND}。 */
    @ExceptionHandler(NotFoundException.class)
    public ProblemDetail handleNotFound(NotFoundException ex, HttpServletRequest request) {
        return ProblemDetails.of(HttpStatus.NOT_FOUND, RestErrorCodes.NOT_FOUND, "Not Found",
                ex.getMessage(), request);
    }

    /** {@code expectedVersion} 不一致（F9）。409 {@code VERSION_CONFLICT}。 */
    @ExceptionHandler(OptimisticConflictException.class)
    public ProblemDetail handleConflict(OptimisticConflictException ex, HttpServletRequest request) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("expectedVersion", ex.expectedVersion());
        properties.put("currentVersion", ex.currentVersion());
        return ProblemDetails.of(HttpStatus.CONFLICT, RestErrorCodes.VERSION_CONFLICT,
                "Version conflict", ex.getMessage(), request, properties);
    }

    /** WIP 上限超過（F6）。409 {@code WIP_LIMIT_EXCEEDED}（UI は force 再送を提案する）。 */
    @ExceptionHandler(WipLimitException.class)
    public ProblemDetail handleWipLimit(WipLimitException ex, HttpServletRequest request) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("columnId", ex.columnId().value().toString());
        properties.put("wipLimit", ex.wipLimit());
        properties.put("currentCount", ex.currentCount());
        return ProblemDetails.of(HttpStatus.CONFLICT, RestErrorCodes.WIP_LIMIT_EXCEEDED,
                "WIP limit exceeded", ex.getMessage(), request, properties);
    }

    /** 列名の重複（4.3）。409 {@code DUPLICATE_COLUMN}。 */
    @ExceptionHandler(DuplicateColumnException.class)
    public ProblemDetail handleDuplicateColumn(DuplicateColumnException ex, HttpServletRequest request) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("title", ex.title());
        return ProblemDetails.of(HttpStatus.CONFLICT, RestErrorCodes.DUPLICATE_COLUMN,
                "Duplicate column", ex.getMessage(), request, properties);
    }

    /** 唯一の列を削除しようとした（F5）。409 {@code LAST_COLUMN}。 */
    @ExceptionHandler(LastColumnException.class)
    public ProblemDetail handleLastColumn(LastColumnException ex, HttpServletRequest request) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("columnId", ex.columnId().value().toString());
        return ProblemDetails.of(HttpStatus.CONFLICT, RestErrorCodes.LAST_COLUMN,
                "Last column", ex.getMessage(), request, properties);
    }

    /** 非空の列削除で {@code reassignTo} 未指定（F5）。409 {@code COLUMN_NOT_EMPTY}。 */
    @ExceptionHandler(ColumnNotEmptyException.class)
    public ProblemDetail handleColumnNotEmpty(ColumnNotEmptyException ex, HttpServletRequest request) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("columnId", ex.columnId().value().toString());
        properties.put("cardCount", ex.cardCount());
        return ProblemDetails.of(HttpStatus.CONFLICT, RestErrorCodes.COLUMN_NOT_EMPTY,
                "Column not empty", ex.getMessage(), request, properties);
    }

    /** 保存失敗（6.2-4）。メモリ上の正は維持したまま 500 {@code INTERNAL}。 */
    @ExceptionHandler(PersistenceException.class)
    public ProblemDetail handlePersistence(PersistenceException ex, HttpServletRequest request) {
        log.error("persistence failure", ex);
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("cause", ex.getMessage());
        return ProblemDetails.of(HttpStatus.INTERNAL_SERVER_ERROR, RestErrorCodes.INTERNAL,
                "Internal Server Error", "failed to persist the board", request, properties);
    }

    /** Redmine 連携が未設定（5.3 の拡張）。503 {@code REDMINE_NOT_CONFIGURED}。 */
    @ExceptionHandler(RedmineNotConfiguredException.class)
    public ProblemDetail handleRedmineNotConfigured(RedmineNotConfiguredException ex, HttpServletRequest request) {
        return ProblemDetails.of(HttpStatus.SERVICE_UNAVAILABLE, RestErrorCodes.REDMINE_NOT_CONFIGURED,
                "Redmine not configured", ex.getMessage(), request);
    }

    /** Redmine Webhook のトークン不一致。401 {@code REDMINE_UNAUTHORIZED}。 */
    @ExceptionHandler(RedmineUnauthorizedException.class)
    public ProblemDetail handleRedmineUnauthorized(RedmineUnauthorizedException ex, HttpServletRequest request) {
        return ProblemDetails.of(HttpStatus.UNAUTHORIZED, RestErrorCodes.REDMINE_UNAUTHORIZED,
                "Unauthorized", ex.getMessage(), request);
    }

    /** Redmine に到達できない・想定外の応答（詳細設計 5.3 の拡張）。502 {@code REDMINE_UNAVAILABLE}。 */
    @ExceptionHandler(RedmineUnavailableException.class)
    public ProblemDetail handleRedmineUnavailable(RedmineUnavailableException ex, HttpServletRequest request) {
        log.warn("redmine unavailable while handling {}", request.getRequestURI(), ex);
        Map<String, Object> properties = new LinkedHashMap<>();
        if (ex.upstreamStatus() != null) {
            properties.put("upstreamStatus", ex.upstreamStatus());
        }
        return ProblemDetails.of(HttpStatus.BAD_GATEWAY, RestErrorCodes.REDMINE_UNAVAILABLE,
                "Redmine unavailable", ex.getMessage(), request, properties);
    }

    /** 想定外。500 {@code INTERNAL}（内部情報は返さない）。 */
    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("unexpected error while handling {}", request.getRequestURI(), ex);
        return ProblemDetails.of(HttpStatus.INTERNAL_SERVER_ERROR, RestErrorCodes.INTERNAL,
                "Internal Server Error", "unexpected error", request);
    }
}
