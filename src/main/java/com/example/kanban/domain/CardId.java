package com.example.kanban.domain;

import com.example.kanban.domain.exception.ValidationException;

import java.util.Objects;
import java.util.UUID;

/** カード識別子。不変値オブジェクト（詳細設計 4.1）。 */
public record CardId(UUID value) {

    public CardId {
        Objects.requireNonNull(value, "card id must not be null");
    }

    public static CardId random() {
        return new CardId(UUID.randomUUID());
    }

    /** 文字列から生成。不正値は {@link ValidationException}（Web 層では 400/404 に変換）。 */
    public static CardId of(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ValidationException("card id must not be blank");
        }
        try {
            return new CardId(UUID.fromString(raw.trim()));
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("invalid card id: " + raw);
        }
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
