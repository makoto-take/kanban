package com.example.kanban.persistence;

import com.example.kanban.config.KanbanProperties;
import com.example.kanban.domain.Board;
import com.example.kanban.domain.Card;
import com.example.kanban.domain.Column;
import com.example.kanban.domain.ColumnId;
import com.example.kanban.domain.Priority;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 詳細設計 M2: JSON ファイル永続化の往返・移行・アトミック性（6. / NF3）。 */
class JsonFileKanbanRepositoryTest {

    @TempDir
    Path directory;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private Path dataFile;
    private JsonFileKanbanRepository repository;

    @BeforeEach
    void setUp() {
        dataFile = directory.resolve("kanban-data.json");
        repository = newRepository(1);
    }

    private JsonFileKanbanRepository newRepository(int schemaVersion) {
        KanbanProperties properties = new KanbanProperties(
                dataFile, "My Board", schemaVersion, DataSize.ofMegabytes(1),
                List.of("未着手", "進行中", "完了"), KanbanProperties.Persistence.JSON, true);
        return new JsonFileKanbanRepository(jsonMapper, new FileStore(), new BoardMapper(),
                new BoardMigrations(), properties);
    }

    private Board sampleBoard() {
        Board board = Board.create(UUID.randomUUID(), "My Board", List.of("未着手", "進行中"),
                Instant.parse("2026-12-13T00:00:00Z"));
        List<Column> columns = board.columns();
        ColumnId todo = columns.get(0).id();
        ColumnId doing = columns.get(1).id();
        board.addCard(todo, "ログイン画面の実装", "フォーム検証を入れる", Priority.HIGH,
                List.of("ui", "auth"), "tanaka", LocalDate.parse("2026-12-20"));
        board.addCard(todo, "UI 修正", null, Priority.LOW, List.of(), null, null);
        board.addCard(doing, "API 実装", null, Priority.MEDIUM, List.of("auth"), null, null);
        board.changeColumnWipLimit(doing, 3);
        return board;
    }

    @Test
    @DisplayName("6.1: ファイル不在時は列を持たない空ボードを返す")
    void loadWithoutFile() throws IOException {
        Board board = repository.load();

        assertThat(board.columns()).isEmpty();
        assertThat(board.name()).isEqualTo("My Board");
        assertThat(board.version()).isZero();
    }

    @Test
    @DisplayName("6.2: 保存→読込で ID・順序・版数・全フィールドが一致する")
    void saveAndLoadRoundTrip() throws IOException {
        Board saved = sampleBoard();
        repository.save(saved);
        Board loaded = repository.load();

        assertThat(loaded.id()).isEqualTo(saved.id());
        assertThat(loaded.name()).isEqualTo(saved.name());
        assertThat(loaded.version()).isEqualTo(saved.version());
        assertThat(loaded.updatedAt()).isEqualTo(saved.updatedAt());
        assertThat(loaded.columns()).extracting(Column::title).containsExactly("未着手", "進行中");
        assertThat(loaded.columns().get(1).wipLimit()).isEqualTo(3);

        List<Card> savedCards = saved.columns().get(0).cards();
        List<Card> loadedCards = loaded.columns().get(0).cards();
        assertThat(loadedCards).extracting(Card::id).containsExactly(
                savedCards.get(0).id(), savedCards.get(1).id());
        Card first = loadedCards.get(0);
        assertThat(first.title()).isEqualTo("ログイン画面の実装");
        assertThat(first.description()).isEqualTo("フォーム検証を入れる");
        assertThat(first.priority()).isEqualTo(Priority.HIGH);
        assertThat(first.labelNames()).containsExactly("ui", "auth");
        assertThat(first.assignee()).isEqualTo("tanaka");
        assertThat(first.dueDate()).isEqualTo(LocalDate.parse("2026-12-20"));
        assertThat(first.createdAt()).isEqualTo(savedCards.get(0).createdAt());
    }

    @Test
    @DisplayName("6.3: ルートに schemaVersion を書き出す")
    void writesSchemaVersion() throws IOException {
        repository.save(sampleBoard());

        JsonNode root = jsonMapper.readTree(Files.readString(dataFile));
        assertThat(root.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(root.path("columns").isArray()).isTrue();

        // 6.3: Instant は ISO-8601、dueDate は yyyy-MM-dd
        String updatedAt = root.path("updatedAt").asText();
        assertThat(updatedAt).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z");
        assertThat(Instant.parse(updatedAt)).isAfter(Instant.parse("2020-01-01T00:00:00Z"));
        assertThat(root.path("columns").get(0).path("cards").get(0).path("dueDate").asText())
                .isEqualTo("2026-12-20");
    }
    @Test
    @DisplayName("NF3: 保存後に一時ファイル（*.tmp.*）が残らない")
    void leavesNoTempFiles() throws IOException {
        repository.save(sampleBoard());
        repository.save(sampleBoard());

        try (var files = Files.list(directory)) {
            List<String> names = files.map(path -> path.getFileName().toString()).toList();
            assertThat(names).containsExactly("kanban-data.json");
        }
    }

    @Test
    @DisplayName("6.3: schemaVersion 無し（初期形式）は v1 として読める")
    void loadsFileWithoutSchemaVersion() throws IOException {
        Board board = sampleBoard();
        repository.save(board);
        JsonNode root = jsonMapper.readTree(Files.readString(dataFile));
        ((ObjectNode) root).remove("schemaVersion");
        Files.writeString(dataFile, jsonMapper.writeValueAsString(root));

        Board loaded = repository.load();

        assertThat(loaded.columns()).hasSize(2);
        assertThat(loaded.cardCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("6.3: サポートより新しい schemaVersion は UnsupportedSchemaException")
    void rejectsUnsupportedSchemaVersion() throws IOException {
        Board board = sampleBoard();
        repository.save(board);
        JsonNode root = jsonMapper.readTree(Files.readString(dataFile));
        ((ObjectNode) root).put("schemaVersion", 99);
        Files.writeString(dataFile, jsonMapper.writeValueAsString(root));

        assertThatThrownBy(() -> newRepository(1).load())
                .isInstanceOf(UnsupportedSchemaException.class)
                .hasMessageContaining("unsupported schemaVersion 99");
    }

    @Test
    @DisplayName("6.3: BoardMigrations は現行版数へ揃える")
    void migrationsBumpVersion() {
        var root = jsonMapper.createObjectNode();
        root.put("schemaVersion", 0);

        int applied = new BoardMigrations().migrate(root, 1);

        assertThat(applied).isEqualTo(1);
        assertThat(root.path("schemaVersion").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("6.2: 破損 JSON は PersistenceException（FileStore は元のファイルを保持する）")
    void failsOnMalformedJson() throws IOException {
        Files.writeString(dataFile, "{ this is not json ");

        assertThatThrownBy(() -> repository.load()).isInstanceOf(PersistenceException.class);
        assertThat(Files.readString(dataFile)).startsWith("{ this is not json");
    }

    @Test
    @DisplayName("6.2: 空ファイル（JSON オブジェクト以外）は PersistenceException")
    void failsOnNonObjectJson() throws IOException {
        Files.writeString(dataFile, "[]");

        assertThatThrownBy(() -> repository.load()).isInstanceOf(PersistenceException.class);
    }

    @Test
    @DisplayName("F8: 複数回の保存で最新版が復元される（自動保存相当）")
    void repeatedSavesKeepLatestState() throws IOException {
        Board board = sampleBoard();
        board.addCard(board.columns().get(1).id(), "追加", null, null, List.of(), null, null);
        repository.save(board);

        Board reloaded = repository.load();
        reloaded.addCard(reloaded.columns().get(0).id(), "もう一件", null, null, List.of(), null, null);
        repository.save(reloaded);

        Board finalState = newRepository(1).load();
        assertThat(finalState.cardCount()).isEqualTo(5);
        assertThat(finalState.version()).isEqualTo(reloaded.version());
        assertThat(finalState.columns().get(0).cards().get(2).title()).isEqualTo("もう一件");
    }
}

