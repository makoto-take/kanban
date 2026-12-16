package com.example.kanban.application;

import com.example.kanban.application.dto.BoardDto;
import com.example.kanban.application.dto.CardDto;
import com.example.kanban.application.dto.ColumnDto;
import com.example.kanban.application.dto.CreateCardRequest;
import com.example.kanban.application.dto.CreateColumnRequest;
import com.example.kanban.application.dto.LabelUsageDto;
import com.example.kanban.application.dto.MoveColumnRequest;
import com.example.kanban.application.dto.MoveRequest;
import com.example.kanban.application.dto.UpdateCardRequest;
import com.example.kanban.application.dto.UpdateColumnRequest;
import com.example.kanban.config.KanbanProperties;
import com.example.kanban.domain.Board;
import com.example.kanban.domain.CardId;
import com.example.kanban.domain.Column;
import com.example.kanban.domain.ColumnId;
import com.example.kanban.domain.Priority;
import com.example.kanban.domain.exception.NotFoundException;
import com.example.kanban.domain.exception.OptimisticConflictException;
import com.example.kanban.domain.exception.WipLimitException;
import com.example.kanban.persistence.BoardMapper;
import com.example.kanban.persistence.KanbanRepository;
import com.example.kanban.persistence.PersistenceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 詳細設計 M3: {@link KanbanService} の版数・WIP・PATCH セマンティクス（Mock repository）。 */
class KanbanServiceTest {

    private KanbanRepository repository;
    private KanbanService service;
    private ColumnId todo;
    private ColumnId doing;
    private ColumnId done;

    @BeforeEach
    void setUp() throws IOException {
        Board seeded = Board.create(UUID.fromString("00000000-0000-0000-0000-000000000001"), "My Board",
                List.of("未着手", "進行中", "完了"), Instant.parse("2026-12-13T00:00:00Z"));
        List<Column> columns = seeded.columns();
        todo = columns.get(0).id();
        doing = columns.get(1).id();
        done = columns.get(2).id();

        repository = mock(KanbanRepository.class);
        when(repository.load()).thenReturn(seeded);
        KanbanProperties properties = new KanbanProperties(
                java.nio.file.Path.of("target", "kanban-service-test.json"), "My Board", 1,
                DataSize.ofMegabytes(1), List.of("未着手", "進行中", "完了"),
                KanbanProperties.Persistence.JSON, true);
        service = new KanbanService(repository, new BoardMapper(), properties, Clock.systemUTC());
        service.loadOnStartup();
    }

    private CardDto createCard(String title, UUID columnId) {
        return service.createCard(new CreateCardRequest(title, null, null, null, null, null, columnId, null, null));
    }

    @Test
    @DisplayName("F1: 空ボードで起動すると既定 3 列を生成して保存する")
    void startupSeedsDefaultColumns() throws IOException {
        KanbanRepository emptyRepository = mock(KanbanRepository.class);
        when(emptyRepository.load()).thenReturn(Board.empty("My Board", Instant.now()));
        KanbanService fresh = new KanbanService(emptyRepository, new BoardMapper(), properties(), Clock.systemUTC());

        fresh.loadOnStartup();

        assertThat(fresh.boardSnapshot(null, null, null, null).columns())
                .extracting(ColumnDto::title).containsExactly("未着手", "進行中", "完了");
        verify(emptyRepository).save(any(Board.class));
    }

    private KanbanProperties properties() {
        return new KanbanProperties(java.nio.file.Path.of("target", "kanban-service-test.json"),
                "My Board", 1, DataSize.ofMegabytes(1), List.of("未着手", "進行中", "完了"),
                KanbanProperties.Persistence.JSON, true);
    }

    @Test
    @DisplayName("F9: 変更ごとに version が単調増加し、DTO に載る")
    void versionIncreasesMonotonically() {
        long start = service.boardSnapshot(null, null, null, null).version();

        CardDto created = createCard("A", todo.value());
        service.updateCard(new CardId(created.id()),
                new UpdateCardRequest("B", null, null, null, null, null, null, null, null));

        BoardDto after = service.boardSnapshot(null, null, null, null);
        assertThat(after.version()).isEqualTo(start + 2);
        assertThat(after.columns()).hasSize(3);
    }
    @Test
    @DisplayName("F9: expectedVersion 不一致は VERSION_CONFLICT で、保存は行わない")
    void rejectsStaleExpectedVersion() throws IOException {
        assertThatThrownBy(() -> service.createCard(new CreateCardRequest(
                "A", null, null, null, null, null, todo.value(), null, 999L)))
                .isInstanceOf(OptimisticConflictException.class);

        verify(repository, never()).save(any(Board.class));
    }

    @Test
    @DisplayName("F2: columnId 省略時は最初の列、index 指定は列内位置になる")
    void createCardDefaultsToFirstColumn() {
        service.createCard(new CreateCardRequest(
                "A", null, null, null, null, null, null, null, null));
        service.createCard(new CreateCardRequest(
                "B", null, null, null, null, null, doing.value(), 0, null));

        BoardDto snapshot = service.boardSnapshot(null, null, null, null);
        assertThat(snapshot.columns().get(0).cards()).extracting(CardDto::title).containsExactly("A");
        assertThat(snapshot.columns().get(1).cards()).extracting(CardDto::title).containsExactly("B");
        assertThat(snapshot.columns().get(2).cards()).isEmpty();
    }

    @Test
    @DisplayName("F4/F6: 移動はスナップショットを返し、列をまたぐと WIP 上限を検査する")
    void moveRespectsWipLimit() {
        service.addColumn(new CreateColumnRequest("Review", 1, null, null));
        CardDto card = createCard("A", todo.value());
        UUID reviewId = service.boardSnapshot(null, null, null, null).columns().stream()
                .filter(column -> column.title().equals("Review")).findFirst().orElseThrow().id();
        createCard("occupied", reviewId);

        assertThatThrownBy(() -> service.moveCard(new CardId(card.id()),
                new MoveRequest(reviewId, 0, false, null)))
                .isInstanceOf(WipLimitException.class);

        BoardDto forced = service.moveCard(new CardId(card.id()), new MoveRequest(reviewId, 0, true, null));
        assertThat(forced.columns().stream().filter(c -> c.id().equals(reviewId))
                .findFirst().orElseThrow().cards()).extracting(CardDto::title)
                .containsExactly("A", "occupied");
    }

    @Test
    @DisplayName("F3: PATCH は null 据え置き / clear で明示クリア")
    void patchMergeSemantics() {
        CardDto created = service.createCard(new CreateCardRequest("A", "desc", "HIGH",
                List.of("ui"), "tanaka", java.time.LocalDate.parse("2026-12-20"),
                todo.value(), null, null));

        CardDto patched = service.updateCard(new CardId(created.id()), new UpdateCardRequest(
                null, null, null, null, null, null, null, List.of("labels", "dueDate"), null));

        assertThat(patched.title()).isEqualTo("A");
        assertThat(patched.description()).isEqualTo("desc");
        assertThat(patched.priority()).isEqualTo(Priority.HIGH);
        assertThat(patched.labels()).isEmpty();
        assertThat(patched.dueDate()).isNull();
        assertThat(patched.assignee()).isEqualTo("tanaka");
    }

    @Test
    @DisplayName("F3: 存在しないカードの PATCH / DELETE は NOT_FOUND")
    void unknownCardIsNotFound() {
        CardId missing = CardId.random();

        assertThatThrownBy(() -> service.updateCard(missing,
                new UpdateCardRequest("x", null, null, null, null, null, null, null, null)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.deleteCard(missing, null)).isInstanceOf(NotFoundException.class);
    }
    @Test
    @DisplayName("F2: ラベルは送信順を保持する（保存 JSON の差分が揺れない）")
    void createKeepsLabelOrder() {
        CardDto created = service.createCard(new CreateCardRequest(
                "A", null, null, List.of("db", "h2", "zeta", "alpha"), null, null, todo.value(), null, null));

        assertThat(created.labels()).containsExactly("db", "h2", "zeta", "alpha");
    }

    @Test
    @DisplayName("F5: 列の削除（reassignTo）・並び替え・WIP 更新")
    void columnOperations() {
        CardDto card = createCard("A", done.value());
        ColumnDto hold = service.addColumn(new CreateColumnRequest("Hold", 0, null, null));

        service.deleteColumn(new ColumnId(done.value()), new ColumnId(hold.id()), null);
        BoardDto afterDelete = service.boardSnapshot(null, null, null, null);
        assertThat(afterDelete.columns()).extracting(ColumnDto::title).containsExactly("未着手", "進行中", "Hold");
        assertThat(afterDelete.columns().get(2).cards()).extracting(CardDto::title).containsExactly("A");

        service.moveColumn(new ColumnId(hold.id()), new MoveColumnRequest(0, null));
        ColumnDto renamed = service.updateColumn(new ColumnId(todo.value()),
                new UpdateColumnRequest("Todo", 4, null));

        BoardDto reordered = service.boardSnapshot(null, null, null, null);
        assertThat(reordered.columns()).extracting(ColumnDto::title).containsExactly("Hold", "Todo", "進行中");
        assertThat(renamed.wipLimit()).isEqualTo(4);
    }

    @Test
    @DisplayName("F7: 絞り込みは列を保持したまま該当カードのみ返す（AND 条件）")
    void snapshotFilteringKeepsColumns() {
        createTagged("ログイン画面", "ui", "HIGH");
        createTagged("API 実装", "auth", "LOW");

        BoardDto filtered = service.boardSnapshot("api", List.of("auth"), List.of("LOW"), null);
        assertThat(filtered.columns()).hasSize(3);
        assertThat(filtered.columns().get(0).cards()).extracting(CardDto::title).containsExactly("API 実装");

        BoardDto mismatched = service.boardSnapshot("ログイン", List.of("auth"), null, null);
        assertThat(mismatched.columns().stream().mapToInt(column -> column.cards().size()).sum()).isZero();
    }

    private CardDto createTagged(String title, String label, String priority) {
        return service.createCard(new CreateCardRequest(title, null, priority,
                List.of(label), null, null, todo.value(), null, null));
    }

    @Test
    @DisplayName("F7: limit は返すカード総数を打ち切る")
    void snapshotLimitTruncates() {
        for (int i = 0; i < 5; i++) {
            createCard("card-" + i, todo.value());
        }

        BoardDto limited = service.boardSnapshot(null, null, null, 2);

        assertThat(limited.columns().stream().mapToInt(column -> column.cards().size()).sum()).isEqualTo(2);
    }

    @Test
    @DisplayName("GET /api/labels: 使用件数を集計する（ラベルは正規化して同一視）")
    void labelUsageCounts() {
        createTagged("A", "ui", "LOW");
        createTagged("B", "UI", "LOW");
        createTagged("C", "auth", "LOW");

        assertThat(service.labelUsage()).containsExactlyInAnyOrder(
                new LabelUsageDto("ui", 2L), new LabelUsageDto("auth", 1L));
    }

    @Test
    @DisplayName("6.2-4: 保存失敗は PersistenceException。メモリ側の変更はロールバックされる")
    void wrapsPersistenceFailure() throws IOException {
        doThrow(new IOException("disk full")).when(repository).save(any(Board.class));

        assertThatThrownBy(() -> createCard("A", todo.value())).isInstanceOf(PersistenceException.class);
        assertThat(service.currentVersion()).isEqualTo(0L);
        assertThat(service.boardSnapshot(null, null, null, null).columns().get(0).cards()).isEmpty();
    }

    @Test
    @DisplayName("6.2-2: 更新ごとに write-through で保存する")
    void savesOnEveryMutation() throws IOException {
        createCard("A", todo.value());
        createCard("B", todo.value());
        service.deleteColumn(new ColumnId(done.value()), null, null);

        verify(repository, times(3)).save(any(Board.class));
    }

    @Test
    @DisplayName("7.: 並列読み取り・逐次更新でデータが壊れない")
    void concurrentReadsAreSafe() throws InterruptedException {
        CardDto[] created = new CardDto[20];
        List<Thread> writers = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            int index = i;
            writers.add(new Thread(() -> created[index] = createCard("card-" + index, todo.value())));
        }
        List<Thread> readers = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            readers.add(new Thread(() -> {
                for (int round = 0; round < 20; round++) {
                    service.boardSnapshot(null, null, null, null);
                }
            }));
        }
        java.util.stream.Stream.concat(writers.stream(), readers.stream()).forEach(Thread::start);
        for (Thread thread : java.util.stream.Stream.concat(writers.stream(), readers.stream()).toList()) {
            thread.join();
        }

        BoardDto snapshot = service.boardSnapshot(null, null, null, null);
        assertThat(snapshot.columns().get(0).cards()).hasSize(20);
        assertThat(snapshot.version()).isEqualTo(20L);
    }
}

