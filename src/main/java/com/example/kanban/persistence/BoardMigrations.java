package com.example.kanban.persistence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/**
 * 永続化 JSON のマイグレーション（詳細設計 6.3）。
 *
 * <p>{@code schemaVersion} がない初期ファイルは v1 として扱い、読み取り易い形へ寄せる。
 * サポート外の版数は {@link UnsupportedSchemaException}。
 */
@Component
public class BoardMigrations {

    private static final Logger log = LoggerFactory.getLogger(BoardMigrations.class);

    /** 現状のスキーマ版数（書き出し時にルートへ記述する）。 */
    public static final int CURRENT_VERSION = 1;

    /**
     * ルートノードを受け取り、現行版数へ揃えて返す（入力ノードは破壊的に更新する）。
     *
     * @param supportedVersion アプリがサポートする版数（{@code kanban.schema-version}）
     */
    public int migrate(ObjectNode root, int supportedVersion) {
        int found = root.path("schemaVersion").asInt(0);
        if (found <= 0) {
            log.info("schemaVersion is missing; assuming version {}", CURRENT_VERSION);
            found = CURRENT_VERSION;
        }
        if (found > supportedVersion) {
            throw new UnsupportedSchemaException(found, supportedVersion);
        }
        for (int version = found; version < supportedVersion; version++) {
            migrateToNext(root, version);
        }
        root.put("schemaVersion", supportedVersion);
        return supportedVersion;
    }

    /** 将来の版上げはここに段を追加する（例: 1 -> 2 で fractional index 追加）。 */
    private void migrateToNext(ObjectNode root, int fromVersion) {
        log.debug("no migration registered for schemaVersion {}", fromVersion);
    }
}
