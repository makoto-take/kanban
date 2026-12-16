package com.example.kanban.application.dto;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Redmine 課題のプレビュー（{@code GET /api/redmine/issues}）。
 *
 * <p>{@code imported} / {@code cardId} はボード側の外部参照（{@code CardSource}）と照合した結果で、
 * 取り込み済みかどうかを UI が判断するのに使う。
 */
public record RedmineIssueDto(
        int id,
        String subject,
        String project,
        String tracker,
        String status,
        String priority,
        String assignee,
        LocalDate dueDate,
        String url,
        boolean closed,
        boolean imported,
        UUID cardId) {
}
