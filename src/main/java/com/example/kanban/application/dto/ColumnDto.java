package com.example.kanban.application.dto;

import java.util.List;
import java.util.UUID;

/** 列の API / 永続化表現（{@code wipLimit = 0} は無制限、詳細設計 5.2）。 */
public record ColumnDto(
        UUID id,
        String title,
        int wipLimit,
        List<CardDto> cards) {
}
