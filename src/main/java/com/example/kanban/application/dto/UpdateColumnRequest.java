package com.example.kanban.application.dto;

import com.example.kanban.domain.Column;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** 列の名称 / WIP 上限の部分更新（F5 / F6 / PATCH /api/columns/{id}）。 */
public record UpdateColumnRequest(
        @Size(min = 1, max = Column.TITLE_MAX_LENGTH) String title,
        @Min(0) @Max(Column.WIP_LIMIT_MAX) Integer wipLimit,
        Long expectedVersion) {
}
