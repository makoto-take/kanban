package com.example.kanban.application.dto;

import java.util.List;

/**
 * Redmine 連携の状態（{@code GET /api/redmine/status}）。UI のボタン・ダイアログ表示判断に使う。
 *
 * <p>{@code probe = true} の時だけ実接続を試み {@code totalOpenIssues} を埋める（失敗時は {@code null} と
 * {@code lastError} に理由を残す）。API キーは一切返さない。
 */
public record RedmineStatusDto(
        boolean enabled,
        boolean configured,
        boolean webhookEnabled,
        String baseUrl,
        String projectId,
        String importLabel,
        int maxIssues,
        boolean createMissingColumns,
        boolean updateExisting,
        List<String> statusColumns,
        Integer totalOpenIssues,
        String lastError) {
}
