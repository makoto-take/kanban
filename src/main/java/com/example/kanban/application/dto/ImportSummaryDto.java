package com.example.kanban.application.dto;

import java.util.List;
import java.util.UUID;

/**
 * 外部システム取り込みの実績サマリー（{@code POST /api/redmine/import} のレスポンス）。
 *
 * <p>1 回の取り込みは 1 回の write-through 保存にまとまるため、{@code version} は一括適用後の値になる。
 * {@code wipSkipped} は WIP 上限でスキップされた件数（F6。取り込みは force で上書きしない）。
 */
public record ImportSummaryDto(
        int requested,
        int created,
        int updated,
        int skipped,
        int wipSkipped,
        int failed,
        List<String> columnsCreated,
        long version,
        List<ImportItemDto> items) {

    /** 1 件の結果。{@code outcome} は {@code CREATED / UPDATED / SKIPPED / WIP_SKIPPED / FAILED}。 */
    public record ImportItemDto(
            String sourceId,
            String outcome,
            UUID cardId,
            String columnTitle,
            String reason) {
    }
}
