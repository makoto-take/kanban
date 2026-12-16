package com.example.kanban.redmine;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import tools.jackson.databind.JsonNode;

/**
 * Redmine REST API から得た課題（{@code /issues.json} の 1 件）。
 *
 * <p>Redmine の JSON はプロジェクトごとにフィールドが無かったり null だったりするため、
 * 全てオプショナルとして読み、欠損は {@code null} に寄せる。
 */
public record RedmineIssue(
        int id,
        String project,
        String tracker,
        String status,
        String priority,
        String subject,
        String description,
        String assignee,
        LocalDate dueDate,
        Instant updatedAt,
        boolean closed) {

    /** {@code /issues.json} の {@code issues[]} 要素、{@code /issues/{id}.json} の {@code issue} から作る。 */
    public static RedmineIssue from(JsonNode node) {
        int id = node.path("id").asInt(0);
        if (id <= 0) {
            throw new RedmineUnavailableException("redmine issue payload has no usable id");
        }
        JsonNode status = node.path("status");
        return new RedmineIssue(
                id,
                text(node.path("project").path("name")),
                text(node.path("tracker").path("name")),
                text(status.path("name")),
                text(node.path("priority").path("name")),
                text(node.path("subject")),
                text(node.path("description")),
                // assigned_to.name は "Tanaka Taro" のような全文。運用上はこれで十分。
                text(node.path("assigned_to").path("name")),
                date(node.path("due_date")),
                instant(node.path("updated_on")),
                status.path("is_closed").asBoolean(false));
    }

    /** 検索一致判定（{@code q} が空なら常に一致）。ID 直指定（{@code 123} / {@code #123}）にも応える。 */
    public boolean matches(String q) {
        if (q == null || q.isBlank()) {
            return true;
        }
        String needle = q.trim().toLowerCase(java.util.Locale.ROOT);
        if (needle.startsWith("#")) {
            String digits = needle.substring(1);
            if (!digits.isEmpty() && String.valueOf(id).equals(digits)) {
                return true;
            }
        }
        return contains(subject, needle)
                || contains(description, needle)
                || contains(project, needle)
                || contains(tracker, needle)
                || String.valueOf(id).equals(needle);
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(java.util.Locale.ROOT).contains(needle);
    }

    private static String text(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String raw = node.asText(null);
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static LocalDate date(JsonNode node) {
        String raw = text(node);
        if (raw == null) {
            return null;
        }
        try {
            return LocalDate.parse(raw.length() > 10 ? raw.substring(0, 10) : raw);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static Instant instant(JsonNode node) {
        String raw = text(node);
        if (raw == null) {
            return null;
        }
        try {
            return Instant.parse(raw);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }
}
