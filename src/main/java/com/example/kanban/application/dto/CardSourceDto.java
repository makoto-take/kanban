package com.example.kanban.application.dto;

/**
 * カードの外部システム参照の JSON 表現（{@code com.example.kanban.domain.CardSource} 対応）。
 *
 * <p>Redmine 連携では {@code type = "REDMINE"}、{@code id} は課題番号、{@code url} はブラウザ用のリンク。
 */
public record CardSourceDto(String type, String id, String url) {
}
