package com.example.kanban.persistence;

import com.example.kanban.application.dto.BoardDto;
import com.example.kanban.application.dto.ColumnDto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 永続化 JSON のルート構造（詳細設計 6.3: ルートに {@code schemaVersion} を持つ）。
 *
 * <p>{@link BoardDto} と同じ扁平な構造に {@code schemaVersion} を足した形。API 応答とは分離し、
 * ファイル形式の改版に影響を受けなくする。
 */
record BoardFile(
        int schemaVersion,
        UUID id,
        String name,
        long version,
        Instant updatedAt,
        List<ColumnDto> columns) {

    static BoardFile from(BoardDto dto, int schemaVersion) {
        return new BoardFile(schemaVersion, dto.id(), dto.name(), dto.version(), dto.updatedAt(), dto.columns());
    }

    BoardDto toDto() {
        return new BoardDto(id, name, version, updatedAt, columns);
    }
}
