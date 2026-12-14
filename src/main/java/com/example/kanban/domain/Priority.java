package com.example.kanban.domain;

import com.example.kanban.domain.exception.ValidationException;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** 優先度。{@code rank} は表示・並び替え用の数値（詳細設計 4.1）。 */
public enum Priority {

    NONE(0),
    LOW(1),
    MEDIUM(2),
    HIGH(3),
    URGENT(4);

    private final int rank;

    Priority(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    /** 未指定・空文字は {@link #NONE} として扱う。不正値は {@link ValidationException}。 */
    public static Priority from(String raw) {
        if (raw == null || raw.isBlank()) {
            return NONE;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(p -> p.name().equals(normalized))
                .findFirst()
                .orElseThrow(() -> new ValidationException("invalid priority: " + raw));
    }

    public static Optional<Priority> tryFrom(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.of(NONE);
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        return Arrays.stream(values()).filter(p -> p.name().equals(normalized)).findFirst();
    }

    public boolean isHigherThan(Priority other) {
        return other != null && this.rank > other.rank;
    }
}
