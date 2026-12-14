package com.example.kanban.persistence.jpa;

import com.example.kanban.domain.Board;
import com.example.kanban.domain.Card;
import com.example.kanban.domain.CardId;
import com.example.kanban.domain.Column;
import com.example.kanban.domain.ColumnId;
import com.example.kanban.domain.Priority;
import com.example.kanban.persistence.KanbanRepository;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 設計 11 の拡張点（RDB 化）: H2 + Spring Data JPA 実装の往返・差分同期テスト。
 *
 * <p>{@code h2} プロファイルを有効化し、メモリ上の H2（クラス専有名）で検証する。
 * 起動時に {@code KanbanService} が既定 3 列をシードするため、それを初期状態として扱う。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:h2:mem:kanban-jpa-repo;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "kanban.data-file=target/jpa-repo-absent.json",
        "server.port=0"
})
@ActiveProfiles("h2")
class JpaKanbanRepositoryTest {

    @Autowired
    KanbanRepository repository;

    @Autowired
    BoardRowRepository boardRows;

    @Autowired
    ColumnRowRepository columnRows;

    @Autowired
    CardRowRepository cardRows;

    /** テストごとに表をからっぽへ戻し、既定 3 列のボードを撮り直す（テスト間依存を消す）。 */
    @BeforeEach
    void resetRows() throws IOException {
        cardRows.deleteAll();
        columnRows.deleteAll();
        boardRows.deleteAll();
        repository.save(Board.create(UUID.randomUUID(), "My Board",
                List.of("未着手", "進行中", "完了"), Instant.parse("2026-12-14T00:00:00Z")));
    }

    /** 起動時にシードされた 3 列ボードを読み出す。 */
    private Board loadSeeded() throws IOException {
        Board board = repository.load();
        assertThat(board.columns()).extracting(Column::title).containsExactly("未着手", "進行中", "完了");
        return board;
    }

    private long labelRowCount() {
        return cardRows.findAll().stream().mapToLong(row -> row.getLabels().size()).sum();
    }

    @Test
    @DisplayName("NF5: kanban.persistence=h2 では JPA 実装が選択される")
    void selectsJpaImplementation() {
        assertThat(repository).isInstanceOf(JpaKanbanRepository.class);
    }

    @Test
    @DisplayName("起動シードが board / column 行として保存されている")
    void startupSeedBecomesRows() throws IOException {
        Board board = loadSeeded();

        assertThat(boardRows.count()).isEqualTo(1L);
        assertThat(columnRows.count()).isEqualTo(3L);
        assertThat(cardRows.count()).isZero();
        assertThat(boardRows.findById(board.id())).isPresent();
    }

    @Test
    @DisplayName("6.1 相当: 全フィールド（ラベル・優先度・締切・順序・版数）が往返する")
    void roundTripKeepsEverything() throws IOException {
        Board board = loadSeeded();
        List<Column> columns = board.columns();
        ColumnId todo = columns.get(0).id();
        ColumnId doing = columns.get(1).id();
        board.addCard(todo, "ログイン画面の実装", "フォーム検証を入れる", Priority.HIGH,
                List.of("ui", "auth"), "tanaka", LocalDate.parse("2026-12-20"));
        board.addCard(todo, "UI 修正", null, Priority.LOW, List.of(), null, null);
        Card moved = board.addCard(doing, "API 実装", null, Priority.MEDIUM, List.of("auth"), null, null);
        board.changeColumnWipLimit(doing, 3);
        board.moveCard(moved.id(), todo, 1, false);
        repository.save(board);

        Board loaded = repository.load();

        assertThat(loaded.id()).isEqualTo(board.id());
        assertThat(loaded.name()).isEqualTo(board.name());
        assertThat(loaded.version()).isEqualTo(board.version());
        assertThat(loaded.updatedAt().truncatedTo(ChronoUnit.MILLIS))
                .isEqualTo(board.updatedAt().truncatedTo(ChronoUnit.MILLIS));
        assertThat(loaded.columns()).extracting(Column::title, Column::wipLimit)
                .containsExactly(Tuple.tuple("未着手", 0), Tuple.tuple("進行中", 3), Tuple.tuple("完了", 0));
        Column first = loaded.columns().get(0);
        assertThat(first.cards()).extracting(Card::title)
                .containsExactly("ログイン画面の実装", "API 実装", "UI 修正");
        Card restored = first.cards().get(0);
        Card original = board.requireCard(restored.id());
        assertThat(restored.description()).isEqualTo("フォーム検証を入れる");
        assertThat(restored.priority()).isEqualTo(Priority.HIGH);
        assertThat(restored.labelNames()).containsExactly("ui", "auth");
        assertThat(restored.assignee()).isEqualTo("tanaka");
        assertThat(restored.dueDate()).isEqualTo(LocalDate.parse("2026-12-20"));
        assertThat(restored.createdAt().truncatedTo(ChronoUnit.MILLIS))
                .isEqualTo(original.createdAt().truncatedTo(ChronoUnit.MILLIS));
        assertThat(restored.updatedAt().truncatedTo(ChronoUnit.MILLIS))
                .isEqualTo(original.updatedAt().truncatedTo(ChronoUnit.MILLIS));
    }
    @Test
    @DisplayName("差分同期: 更新は UPDATE で残り、消えた行は DELETE される（行が積み上がらない）")
    void syncKeepsRowsInStep() throws IOException {
        Board board = loadSeeded();
        ColumnId todo = board.columns().get(0).id();
        Card doomed = board.addCard(todo, "A", null, Priority.NONE, List.of("x", "y"), null, null);
        board.addCard(todo, "B", null, Priority.LOW, List.of("x"), null, null);
        board.addCard(todo, "C", null, Priority.NONE, List.of(), null, null);
        repository.save(board);

        assertThat(cardRows.count()).isEqualTo(3L);
        assertThat(labelRowCount()).isEqualTo(3L);

        Board mutated = repository.load();
        mutated.removeCard(doomed.id());
        List<Card> remaining = mutated.columns().get(0).cards();
        Card second = remaining.get(0);
        Card third = remaining.get(1);
        mutated.updateCard(second.id(), "B renamed", "desc", Priority.URGENT,
                List.of("renamed"), "sato", null);
        mutated.moveCard(third.id(), todo, 0, false);   // sort_order の書き戻しを検証
        mutated.moveColumn(mutated.columns().get(2).id(), 0);
        repository.save(mutated);

        Board reloaded = repository.load();
        assertThat(cardRows.count()).isEqualTo(2L);
        assertThat(labelRowCount()).isEqualTo(1L);
        assertThat(reloaded.columns()).extracting(Column::title).containsExactly("完了", "未着手", "進行中");
        assertThat(reloaded.columns().get(1).cards()).extracting(Card::title).containsExactly("C", "B renamed");
        Card renamed = reloaded.requireCard(reloaded.columns().get(1).cards().get(1).id());
        assertThat(renamed.priority()).isEqualTo(Priority.URGENT);
        assertThat(renamed.labelNames()).containsExactly("renamed");
        assertThat(renamed.assignee()).isEqualTo("sato");
        assertThat(renamed.description()).isEqualTo("desc");
    }

    @Test
    @DisplayName("F5 相当: 列削除で列行・カード行・ラベル行が残らず、移管される")
    void columnRemovalCleansRows() throws IOException {
        Board board = loadSeeded();
        ColumnId done = board.columns().get(2).id();
        board.addCard(done, "will be reassigned", null, Priority.NONE, List.of("keep"), null, null);
        repository.save(board);

        Board mutated = repository.load();
        ColumnId hold = mutated.addColumn("Hold", 0, 3).id();
        mutated.removeColumn(new ColumnId(board.columns().get(2).id().value()), hold);
        repository.save(mutated);

        Board reloaded = repository.load();
        assertThat(reloaded.columns()).extracting(Column::title).containsExactly("未着手", "進行中", "Hold");
        assertThat(reloaded.columns().get(2).cards()).extracting(Card::title)
                .containsExactly("will be reassigned");
        assertThat(columnRows.count()).isEqualTo(3L);
        assertThat(cardRows.count()).isEqualTo(1L);
        assertThat(labelRowCount()).isEqualTo(1L);
    }

    @Test
    @DisplayName("F9 相当: board 行に version / updatedAt がそのまま保持される")
    void versionAndTimestampPersist() throws IOException {
        Board board = loadSeeded();
        ColumnId todo = board.columns().get(0).id();
        for (int i = 0; i < 4; i++) {
            board.addCard(todo, "card-" + i, null, Priority.NONE, List.of(), null, null);
        }
        repository.save(board);

        BoardRow row = boardRows.findAll().get(0);

        assertThat(row.getVersion()).isEqualTo(board.version());
        assertThat(row.getUpdatedAt().truncatedTo(ChronoUnit.MILLIS))
                .isEqualTo(board.updatedAt().truncatedTo(ChronoUnit.MILLIS));
        assertThat(Instant.now()).isAfter(row.getUpdatedAt());
    }

    @Test
    @DisplayName("ボード ID が再読込でも安定する（ID 指定で読み出せる）")
    void boardIdStableAcrossReloads() throws IOException {
        UUID id = loadSeeded().id();

        assertThat(repository.load().id()).isEqualTo(id);
        assertThat(boardRows.existsById(id)).isTrue();
        assertThat(new CardId(UUID.randomUUID()).value()).isNotNull();
    }
}

