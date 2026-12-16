package com.example.kanban.application.dto;

import com.example.kanban.domain.Priority;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * カードの API / 永続化表現（詳細設計 5.2 / 6.3）。
 *
 * <p>domain 側に Jackson アノテーションを付けないため、JSON の入出力はこの record だけが行う。
 */
public record CardDto(
        UUID id,
        String title,
        String description,
        Priority priority,
        List<String> labels,
        String assignee,
        LocalDate dueDate,
        Instant createdAt,
        Instant updatedAt,
        CardSourceDto source) {
}
