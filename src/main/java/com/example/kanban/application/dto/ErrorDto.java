package com.example.kanban.application.dto;

import java.util.List;
import java.util.Map;

/**
 * 統一エラーペイロード（詳細設計 5.3）。
 *
 * <p>{@code ProblemDetail} の {@code properties} へ {@code code} と {@code properties} を詰め替えるための補助 DTO。
 */
public record ErrorDto(
        String code,
        String title,
        String detail,
        Map<String, Object> properties,
        List<FieldError> fieldErrors) {

    /** Bean Validation のフィールド別エラー。 */
    public record FieldError(String field, String message) {
    }
}
