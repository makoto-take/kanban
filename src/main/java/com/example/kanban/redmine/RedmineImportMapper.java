package com.example.kanban.redmine;

import com.example.kanban.application.dto.ExternalImportCommand;
import com.example.kanban.domain.Card;
import com.example.kanban.domain.CardSource;
import com.example.kanban.domain.Label;
import com.example.kanban.domain.Priority;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Redmine 課題 → カード取り込み指示の変換（詳細設計 11 の拡張点 = 外部システム連携）。
 *
 * <p>Redmine の値は本アプリの検証上限（title 200 / description 4000 / assignee 100 / label 50）を
 * 超えることがあるため、ここで切り詰めてからドメインへ渡す（取り込みが 1 件の不正データで全滅しないため）。
 * 列マッピング・優先度マッピングは {@link RedmineProperties} 由来。
 */
@Component
public class RedmineImportMapper {

    /** Redmine 標準の優先度名称あたりまでのフォールバック対応（設定で上書き可能）。 */
    private static final List<String> URGENT_HINTS =
            List.of("urgent", "immediate", "highest", "blocker", "critical", "hot", "緊急", "最優先", "至急");
    private static final List<String> HIGH_HINTS = List.of("high", "normal-high", "高", "高め");
    private static final List<String> LOW_HINTS = List.of("low", "lowest", "low priority", "低", "低め");

    private final RedmineProperties properties;

    public RedmineImportMapper(RedmineProperties properties) {
        this.properties = properties;
    }

    /** 課題 1 件を取り込み指示へ変換する。{@code columnTitleOverride} は設定マッピングより優先される。 */
    public ExternalImportCommand toCommand(RedmineIssue issue, String columnTitleOverride) {
        CardSource source = CardSource.redmine(issue.id(), properties.issueUrl(issue.id()));
        String columnTitle = columnTitleOverride != null && !columnTitleOverride.isBlank()
                ? columnTitleOverride.trim()
                : properties.columnTitleFor(issue.status());
        String subject = issue.subject() == null || issue.subject().isBlank()
                ? "Redmine #" + issue.id()
                : issue.subject();
        return new ExternalImportCommand(
                source,
                columnTitle,
                clamp(subject, Card.TITLE_MAX_LENGTH),
                description(issue, source),
                priority(issue),
                labels(issue),
                clamp(issue.assignee(), Card.ASSIGNEE_MAX_LENGTH),
                issue.dueDate());
    }

    /** 本文。Redmine 本文 + 出典（ID・状態・URL）をフッタとして常時載せる。 */
    private String description(RedmineIssue issue, CardSource source) {
        StringBuilder text = new StringBuilder();
        if (issue.description() != null && !issue.description().isBlank()) {
            text.append(issue.description().trim());
        }
        text.append("\n\n---\n");
        text.append("Redmine #").append(issue.id());
        appendIfPresent(text, "project", issue.project());
        appendIfPresent(text, "tracker", issue.tracker());
        appendIfPresent(text, "status", issue.status());
        appendIfPresent(text, "priority", issue.priority());
        if (source.url() != null) {
            text.append("\n").append(source.url());
        }
        return clamp(text.toString(), Card.DESCRIPTION_MAX_LENGTH);
    }

    private static void appendIfPresent(StringBuilder text, String label, String value) {
        if (value != null && !value.isBlank()) {
            text.append(" / ").append(label).append(": ").append(value.trim());
        }
    }

    /** 優先度: 設定マッピング → Redmine 名称のヒューリスティック → {@link Priority#NONE}。 */
    Priority priority(RedmineIssue issue) {
        String mapped = properties.priorityNameFor(issue.priority());
        if (mapped != null) {
            Priority parsed = Priority.tryFrom(mapped).orElse(Priority.NONE);
            if (parsed != Priority.NONE) {
                return parsed;
            }
        }
        String name = issue.priority() == null ? "" : issue.priority().trim().toLowerCase(Locale.ROOT);
        if (name.isEmpty()) {
            return Priority.NONE;
        }
        if (containsAny(name, URGENT_HINTS)) {
            return Priority.URGENT;
        }
        if (containsAny(name, HIGH_HINTS)) {
            return Priority.HIGH;
        }
        if (containsAny(name, LOW_HINTS)) {
            return Priority.LOW;
        }
        return Priority.MEDIUM;
    }

    /**
     * ラベル: 既定ラベル（{@code importLabel}）と Redmine のトラッカー名。
     *
     * <p>ドメインと同じ正規化（trim + 小文字化）を先に行うため、{@code REDMINE} と {@code redmine} が
     * 重複せず、Redmine 側の大小違いでもラベルが増殖しない（詳細設計 4.1）。
     */
    List<String> labels(RedmineIssue issue) {
        Set<String> names = new LinkedHashSet<>();
        addLabel(names, properties.importLabel());
        addLabel(names, issue.tracker());
        List<String> labels = new ArrayList<>(names);
        return labels.size() > Label.MAX_PER_CARD ? labels.subList(0, Label.MAX_PER_CARD) : labels;
    }

    private static void addLabel(Set<String> names, String raw) {
        String normalized = clamp(raw, Label.MAX_NAME_LENGTH);
        if (normalized == null) {
            return;
        }
        names.add(normalized.toLowerCase(Locale.ROOT));
    }

    private static boolean containsAny(String name, List<String> hints) {
        return hints.stream().anyMatch(name::contains);
    }

    private static String clamp(String raw, int maxLength) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }
}
