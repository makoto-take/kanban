package com.example.kanban.application.dto;

/** ラベルとその使用件数（GET /api/labels）。 */
public record LabelUsageDto(String label, long count) {
}
