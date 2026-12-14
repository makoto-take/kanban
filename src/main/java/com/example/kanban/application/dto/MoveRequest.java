package com.example.kanban.application.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/**
 * カードの移動リクエスト（F4 / F6 / POST /api/cards/{id}/move）。
 *
 * <p>{@code index} は移動先の列内添字。{@code index > size} は末尾へ丸め、負値は 400（4.2）。
 * {@code force = true} は WIP 上限検査を省略する（F6）。
 *
 * <p>注意: Jackson 3 は {@code FAIL_ON_NULL_FOR_PRIMITIVES} が既定で有効なため、
 * オプションの真偽値はプリミティブ {@code boolean} ではなく {@code Boolean} で受ける（未指定 = false）。
 */
public record MoveRequest(
        @NotNull UUID columnId,
        @NotNull @Min(0) Integer index,
        Boolean force,
        Long expectedVersion) {

    /** {@code force} 未指定は false として扱う。 */
    public boolean forceOrDefault() {
        return Boolean.TRUE.equals(force);
    }
}
