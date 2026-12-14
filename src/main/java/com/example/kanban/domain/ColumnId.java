package com.example.kanban.domain;

import com.example.kanban.domain.exception.ValidationException;

import java.util.Objects;
import java.util.UUID;

/** 列識別子。不変値オブジェクト（詳細設計 4.1）。 */
public record ColumnId(UUID value) {

    public ColumnId {
        Objects.requireNonNull(value, "column id must not be null");
    }

    public static ColumnId random() {
        return new ColumnId(UUID.randomUUID());
    }

    /** 文字列から生成。不正値は {@link ValidationException}。 */
    public static ColumnId of(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ValidationException("column id must not be blank");
        }
        try {
            return new ColumnId(UUID.fromString(raw.trim()));
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("invalid column id: " + raw);
        }
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
