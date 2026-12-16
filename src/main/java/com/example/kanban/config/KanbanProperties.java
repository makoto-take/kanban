package com.example.kanban.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

import java.nio.file.Path;
import java.util.List;

/**
 * {@code kanban.*} 設定（詳細設計 3.4 / H2 拡張は {@code docs/KanbanH2JpaPersistence.md}）。
 *
 * @param dataFile            永続化ファイルパス（相対なら作業ディレクト基準）
 * @param boardName           新規ボード生成時の名称
 * @param schemaVersion       永続化スキーマ版数（{@code BoardMigrations} で判定）
 * @param maxRequestBodySize  リクエストボディ上限（NF4: 既定 1 MB）
 * @param defaultColumns      既定列（F1: Redmine ステータス対応の 6 列）
 * @param persistence         永続化方式。{@code json}（既定）または {@code h2}
 * @param importFromJson      {@code h2} 採用時に、空の DB へ既存 JSON を取り込むかどうか
 */
@ConfigurationProperties("kanban")
public record KanbanProperties(
        @DefaultValue("kanban-data.json") Path dataFile,
        @DefaultValue("My Board") String boardName,
        @DefaultValue("2") int schemaVersion,
        @DefaultValue("1MB") DataSize maxRequestBodySize,
        @DefaultValue({"新規", "進行中", "解決", "フィードバック", "終了", "却下"}) List<String> defaultColumns,
        @DefaultValue("json") Persistence persistence,
        @DefaultValue("true") boolean importFromJson) {

    public KanbanProperties {
        defaultColumns = defaultColumns == null ? List.of() : List.copyOf(defaultColumns);
        persistence = persistence == null ? Persistence.JSON : persistence;
    }

    /** 永続化方式（設計 11 の拡張点。{@code KanbanRepository} 実装の切り替えに使う）。 */
    public enum Persistence {

        /** JSON ファイル 1 本（設計 v1 の既定）。 */
        JSON,

        /** H2 + Spring Data JPA（設計 v2 相当）。 */
        H2;

        public boolean relational() {
            return this == H2;
        }
    }
}

