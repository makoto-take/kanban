package com.example.kanban.application.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** 列の並び替えリクエスト（F5 / POST /api/columns/{id}/move）。 */
public record MoveColumnRequest(
        @NotNull @Min(0) Integer index,
        Long expectedVersion) {
}
