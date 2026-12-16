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

    /** マーカー無し（初期）ファイルが持つと想定される版数。 */
    public static final int MARKER_LESS_VERSION = 1;

    /**
     * ルートノードを受け取り、現行版数へ揃えて返す（入力ノードは破壊的に更新する）。
     *
     * @param supportedVersion アプリがサポートする版数（{@code kanban.schema-version}）
     */
    public int migrate(ObjectNode root, int supportedVersion) {
        int found = root.path("schemaVersion").asInt(0);
        if (found <= 0) {
            log.info("schemaVersion is missing; assuming version {}", MARKER_LESS_VERSION);
            found = MARKER_LESS_VERSION;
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

    /** 将来の版上げはここに段を追加する（例: 3 -> 4 で fractional index 追加）。 */
    private void migrateToNext(ObjectNode root, int fromVersion) {
        switch (fromVersion) {
            // 1 -> 2: カードに外部システム参照（{@code source}: Redmine 連携など）を追加。
            //         旧ファイルはフィールドが無いだけで、null（＝参照なし）としてそのまま読める。
            case 1 -> log.debug("schemaVersion 1 -> 2: cards gained an optional 'source' field (no rewrite)");
            default -> log.debug("no migration registered for schemaVersion {}", fromVersion);
        }
    }
}
