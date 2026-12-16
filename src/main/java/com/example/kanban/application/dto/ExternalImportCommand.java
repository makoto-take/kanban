package com.example.kanban.application.dto;

import com.example.kanban.domain.CardSource;
import com.example.kanban.domain.Priority;

import java.time.LocalDate;
import java.util.List;

/**
 * 外部システム（Redmine など）からの 1 件の取り込み指示（サービス内部用）。
 *
 * <p>{@code columnTitle} は取り込み先列のタイトル。{@code null} は既定列（最初の列）を意味する。
 * 実際の列解決・列作成は {@code KanbanService#importExternal} が行う。
 */
public record ExternalImportCommand(
        CardSource source,
        String columnTitle,
        String title,
        String description,
        Priority priority,
        List<String> labels,
        String assignee,
        LocalDate dueDate) {
}
