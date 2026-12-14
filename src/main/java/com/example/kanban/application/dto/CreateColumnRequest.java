package com.example.kanban.application.dto;

import com.example.kanban.domain.Column;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 列の作成リクエスト（F5 / POST /api/columns）。
 *
 * <p>{@code wipLimit} 省略時は 0（無制限）。{@code index} 省略時は末尾へ追加する。
 */
public record CreateColumnRequest(
        @NotBlank @Size(max = Column.TITLE_MAX_LENGTH) String title,
        @Min(0) @Max(Column.WIP_LIMIT_MAX) Integer wipLimit,
        Integer index,
        Long expectedVersion) {
}
