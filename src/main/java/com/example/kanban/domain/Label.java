package com.example.kanban.domain;

import com.example.kanban.domain.exception.ValidationException;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * カードラベル。正規化（trim + 小文字化）により {@code UI} と {@code ui} を同一視する（詳細設計 4.1）。
 */
public record Label(String name) {

    public static final int MAX_NAME_LENGTH = 50;
    public static final int MAX_PER_CARD = 8;

    public Label {
        String normalized = normalize(name);
        if (normalized.isEmpty()) {
            throw new ValidationException("label name must not be blank");
        }
        if (normalized.length() > MAX_NAME_LENGTH) {
            throw new ValidationException("label name must be at most " + MAX_NAME_LENGTH + " characters");
        }
        name = normalized;
    }

    public static Label of(String raw) {
        return new Label(raw);
    }

    /** 文字列集合から重複を除いたラベル集合を構築する（挿入順を保持し、JSON の差分を安定させる）。 */
    public static Set<Label> setOf(Iterable<String> rawNames) {
        Set<Label> labels = new LinkedHashSet<>();
        if (rawNames != null) {
            for (String raw : rawNames) {
                labels.add(of(raw));
            }
        }
        if (labels.size() > MAX_PER_CARD) {
            throw new ValidationException("a card can have at most " + MAX_PER_CARD + " labels");
        }
        return Collections.unmodifiableSet(labels);
    }

    private static String normalize(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return name;
    }
}
