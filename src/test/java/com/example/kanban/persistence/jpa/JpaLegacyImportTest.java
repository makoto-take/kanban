package com.example.kanban.persistence.jpa;

import com.example.kanban.domain.Board;
import com.example.kanban.domain.Card;
import com.example.kanban.domain.Column;
import com.example.kanban.domain.Priority;
import com.example.kanban.persistence.KanbanRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * H2 移行時の取り込み（{@code kanban.import-from-json}）: 空の DB へ既存 {@code kanban-data.json} を復元する（設計 11）。
 *
 * <p>取り込みは {@code load()} が 1 度だけ行う。2 回目以降は DB 行を読む。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:h2:mem:kanban-jpa-import;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "server.port=0"
})
@ActiveProfiles("h2")
class JpaLegacyImportTest {

    private static final Path LEGACY_FILE = Path.of("target", "it-jpa-import-" + System.nanoTime() + ".json");

    static {
        try {
            Files.createDirectories(LEGACY_FILE.getParent());
            Files.writeString(LEGACY_FILE, """
                    {
                      "schemaVersion": 1,
                      "id": "11111111-2222-3333-4444-555555555555",
                      "name": "Legacy Board",
                      "version": 7,
                      "updatedAt": "2026-12-13T09:24:11.512Z",
                      "columns": [
                        { "id": "aaaaaaaa-0000-0000-0000-000000000001", "title": "未着手", "wipLimit": 5,
                          "cards": [
                            { "id": "bbbbbbbb-0000-0000-0000-000000000001", "title": "ログイン画面の実装",
                              "description": "フォーム検証を入れる", "priority": "HIGH",
                              "labels": ["ui", "auth"], "assignee": "tanaka", "dueDate": "2026-12-20",
                              "createdAt": "2026-12-10T02:11:00Z", "updatedAt": "2026-12-13T09:20:04Z" } ] },
                        { "id": "aaaaaaaa-0000-0000-0000-000000000002", "title": "完了", "wipLimit": 0, "cards": [] }
                      ]
                    }
                    """);
        } catch (IOException ex) {
            throw new IllegalStateException("failed to write legacy fixture", ex);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("kanban.data-file", () -> LEGACY_FILE.toAbsolutePath().toString());
    }

    @Autowired
    KanbanRepository repository;

    @Autowired
    ColumnRowRepository columnRows;

    @Autowired
    CardRowRepository cardRows;

    @Test
    @DisplayName("空の DB なら既存 JSON を取り込み、board / column / card 行を作る")
    void importsLegacyJsonOnce() throws IOException {
        Board imported = repository.load();

        assertThat(imported.name()).isEqualTo("Legacy Board");
        assertThat(imported.version()).isEqualTo(7L);
        assertThat(imported.updatedAt()).isEqualTo(Instant.parse("2026-12-13T09:24:11.512Z"));
        assertThat(imported.columns()).extracting(Column::title).containsExactly("未着手", "完了");
        assertThat(columnRows.count()).isEqualTo(2L);
        assertThat(cardRows.count()).isEqualTo(1L);

        Card card = imported.columns().get(0).cards().get(0);
        assertThat(card.priority()).isEqualTo(Priority.HIGH);
        assertThat(card.labelNames()).containsExactly("ui", "auth");
        assertThat(card.dueDate()).hasToString("2026-12-20");
        assertThat(card.createdAt()).isEqualTo(Instant.parse("2026-12-10T02:11:00Z"));
        assertThat(card.updatedAt()).isEqualTo(Instant.parse("2026-12-13T09:20:04Z"));
    }

    @Test
    @DisplayName("JSON を取り込んだ ID・版数をそのまま復元できる（板数が増えない）")
    void reloadKeepsIdentity() throws IOException {
        Board first = repository.load();
        Board second = repository.load();

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.version()).isEqualTo(first.version());
        assertThat(first.id()).hasToString("11111111-2222-3333-4444-555555555555");
    }
}
