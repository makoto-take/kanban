package com.example.kanban.application.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * ボードスナップショット（詳細設計 5.2 / 7.）。
 *
 * <p>読み取りは readLock 内でこの不可変スナップショットまで作り、ロック外でシリアライズする。
 * {@code version} はオプティミスティック並行制御の基準（F9）。
 */
public record BoardDto(
        UUID id,
        String name,
        long version,
        Instant updatedAt,
        List<ColumnDto> columns) {
}
