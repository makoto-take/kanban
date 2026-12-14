package com.example.kanban.domain;

import com.example.kanban.domain.exception.ColumnNotEmptyException;
import com.example.kanban.domain.exception.DuplicateColumnException;
import com.example.kanban.domain.exception.LastColumnException;
import com.example.kanban.domain.exception.NotFoundException;
import com.example.kanban.domain.exception.OptimisticConflictException;
import com.example.kanban.domain.exception.ValidationException;
import com.example.kanban.domain.exception.WipLimitException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 詳細設計 M1: {@link Board} のドメイン検証。 */
class BoardTest {

    private Board board;
    private ColumnId todo;
    private ColumnId doing;
    private ColumnId done;

    @BeforeEach
    void setUp() {
        board = Board.create(UUID.randomUUID(), "My Board",
                List.of("未着手", "進行中", "完了"), Instant.parse("2026-12-13T00:00:00Z"));
        List<Column> columns = board.columns();
        todo = columns.get(0).id();
        doing = columns.get(1).id();
        done = columns.get(2).id();
    }

    @Test
    @DisplayName("F1: 既定 3 列で生成され、版数は 0 から始まる")
    void createSeedsDefaultColumns() {
        assertThat(board.columns()).extracting(Column::title).containsExactly("未着手", "進行中", "完了");
        assertThat(board.version()).isZero();
        assertThat(board.cardCount()).isZero();
    }

    @Test
    @DisplayName("F2: カードは列末尾に追加され、変更のたびに版数が進む")
    void addCardAppendsAndBumpsVersion() {
        Card first = board.addCard(todo, "A", null, Priority.LOW, List.of(), null, null);
        Card second = board.addCard(todo, "B", null, null, List.of(), null, null);

        assertThat(board.column(todo).orElseThrow().cards())
                .extracting(Card::id).containsExactly(first.id(), second.id());
        assertThat(board.version()).isEqualTo(2L);
    }

    @Test
    @DisplayName("F2: 存在しない列 ID は NOT_FOUND")
    void addCardToUnknownColumn() {
        assertThatThrownBy(() -> board.addCard(new ColumnId(UUID.randomUUID()), "A",
                null, null, List.of(), null, null))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("F2: タイトル必須（空白は VALIDATION）")
    void addCardRejectsBlankTitle() {
        assertThatThrownBy(() -> board.addCard(todo, "  ", null, null, List.of(), null, null))
                .isInstanceOf(ValidationException.class);
        assertThat(board.version()).isZero();
    }

    @Test
    @DisplayName("F3: 更新で card.updatedAt と board.version が進む（null マージはサービス側の責務）")
    void updateCardBumpsBothTimestamps() {
        Card card = board.addCard(todo, "A", "desc", Priority.LOW, List.of("ui"), "tanaka", null);
        Instant before = card.updatedAt();

        Card updated = board.updateCard(card.id(), "A2", "desc2", Priority.HIGH,
                List.of("ui", "auth"), "suzuki", LocalDate.parse("2026-12-25"));

        assertThat(updated.title()).isEqualTo("A2");
        assertThat(updated.description()).isEqualTo("desc2");
        assertThat(updated.priority()).isEqualTo(Priority.HIGH);
        assertThat(updated.labelNames()).containsExactly("ui", "auth");
        assertThat(updated.assignee()).isEqualTo("suzuki");
        assertThat(updated.dueDate()).isEqualTo(LocalDate.parse("2026-12-25"));
        assertThat(updated.updatedAt()).isAfterOrEqualTo(before);
        assertThat(board.version()).isEqualTo(2L);
    }

    @Test
    @DisplayName("F3: 存在しないカードの削除・更新は NOT_FOUND")
    void removeUnknownCard() {
        CardId missing = new CardId(UUID.randomUUID());
        assertThatThrownBy(() -> board.removeCard(missing)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> board.updateCard(missing, "x", null, null, List.of(), null, null))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("F4: 列間移動で所有者と順序が変わる")
    void moveCardAcrossColumns() {
        Card card = board.addCard(todo, "A", null, null, List.of(), null, null);
        board.addCard(doing, "B", null, null, List.of(), null, null);

        board.moveCard(card.id(), doing, 0, false);

        assertThat(board.column(todo).orElseThrow().cards()).isEmpty();
        assertThat(board.column(doing).orElseThrow().cards()).extracting(Card::title).containsExactly("A", "B");
    }
    @Test
    @DisplayName("F4: 同列内の並び替え。index > size は末尾へ丸める（4.2）")
    void moveCardWithinColumnClampsIndex() {
        Card a = board.addCard(todo, "A", null, null, List.of(), null, null);
        board.addCard(todo, "B", null, null, List.of(), null, null);
        board.addCard(todo, "C", null, null, List.of(), null, null);

        board.moveCard(a.id(), todo, 99, false);

        assertThat(board.column(todo).orElseThrow().cards()).extracting(Card::title)
                .containsExactly("B", "C", "A");
    }

    @Test
    @DisplayName("4.2: 負の index は VALIDATION")
    void moveCardRejectsNegativeIndex() {
        Card card = board.addCard(todo, "A", null, null, List.of(), null, null);
        assertThatThrownBy(() -> board.moveCard(card.id(), doing, -1, false))
                .isInstanceOf(ValidationException.class);
        assertThat(board.column(todo).orElseThrow().size()).isEqualTo(1);
    }

    @Test
    @DisplayName("F6: WIP 上限超過の移動は 409。force で回避できる")
    void moveCardRespectsWipLimit() {
        board.changeColumnWipLimit(doing, 1);
        board.addCard(doing, "busy", null, null, List.of(), null, null);
        Card card = board.addCard(todo, "A", null, null, List.of(), null, null);

        assertThatThrownBy(() -> board.moveCard(card.id(), doing, 0, false))
                .isInstanceOf(WipLimitException.class)
                .satisfies(ex -> assertThat(((WipLimitException) ex).wipLimit()).isEqualTo(1));

        board.moveCard(card.id(), doing, 0, true);
        assertThat(board.column(doing).orElseThrow().size()).isEqualTo(2);
    }

    @Test
    @DisplayName("F6: 同列内の並び替えは WIP 上限を検査しない")
    void moveWithinColumnIgnoresWipLimit() {
        board.changeColumnWipLimit(todo, 2);
        board.addCard(todo, "A", null, null, List.of(), null, null);
        Card b = board.addCard(todo, "B", null, null, List.of(), null, null);

        board.moveCard(b.id(), todo, 0, false);

        assertThat(board.column(todo).orElseThrow().cards()).extracting(Card::title).containsExactly("B", "A");
    }

    @Test
    @DisplayName("4.3: 列名の重複は DUPLICATE_COLUMN（追加・名称変更とも）")
    void columnTitlesMustBeUnique() {
        assertThatThrownBy(() -> board.addColumn("未着手", 0, 3)).isInstanceOf(DuplicateColumnException.class);
        assertThatThrownBy(() -> board.renameColumn(doing, "完了")).isInstanceOf(DuplicateColumnException.class);

        Column renamed = board.renameColumn(doing, "  Review  ");
        assertThat(renamed.title()).isEqualTo("Review");
    }

    @Test
    @DisplayName("F5: 列の追加位置と並び替え")
    void addAndMoveColumns() {
        Column review = board.addColumn("Review", 3, 1);
        assertThat(board.columns()).extracting(Column::title)
                .containsExactly("未着手", "Review", "進行中", "完了");

        board.moveColumn(review.id(), 3);
        assertThat(board.columns()).extracting(Column::title)
                .containsExactly("未着手", "進行中", "完了", "Review");
    }
    @Test
    @DisplayName("F5: 非空の列削除は reassignTo 必須。移管は列末尾へ積む")
    void removeColumnReassignsCards() {
        board.addCard(todo, "A", null, null, List.of(), null, null);
        board.addCard(todo, "B", null, null, List.of(), null, null);
        board.addCard(done, "Z", null, null, List.of(), null, null);

        assertThatThrownBy(() -> board.removeColumn(todo, null)).isInstanceOf(ColumnNotEmptyException.class);

        board.removeColumn(todo, done);

        assertThat(board.columns()).extracting(Column::title).containsExactly("進行中", "完了");
        assertThat(board.column(done).orElseThrow().cards()).extracting(Card::title)
                .containsExactly("Z", "A", "B");
    }

    @Test
    @DisplayName("F5: 空の列は移管先なしで削除できる。最終列は LAST_COLUMN")
    void cannotRemoveLastColumn() {
        board.removeColumn(done, null);
        board.removeColumn(doing, todo);
        assertThat(board.columns()).hasSize(1);

        assertThatThrownBy(() -> board.removeColumn(todo, null)).isInstanceOf(LastColumnException.class);
    }

    @Test
    @DisplayName("F9: expectedVersion 不一致は VERSION_CONFLICT。負値は検証スキップ")
    void assertVersion() {
        board.assertVersion(0L);
        board.assertVersion(-1L);
        assertThatThrownBy(() -> board.assertVersion(7L))
                .isInstanceOf(OptimisticConflictException.class)
                .satisfies(ex -> assertThat(((OptimisticConflictException) ex).currentVersion()).isZero());
    }

    @Test
    @DisplayName("F7: 検索は q / label / priority の AND 条件（label 内は大小無視の OR）")
    void searchCombinesConditions() {
        Card login = board.addCard(todo, "ログイン画面の実装", "フォーム検証を入れる",
                Priority.HIGH, List.of("ui", "auth"), null, null);
        Card api = board.addCard(doing, "API 実装", null, Priority.LOW, List.of("auth"), null, null);
        Card uiFix = board.addCard(done, "UI 修正", null, Priority.LOW, List.of("UI"), null, null);

        assertThat(board.search("ui", null, null)).containsExactly(uiFix);
        assertThat(board.search("検証", null, null)).containsExactly(login);
        assertThat(board.search(null, Label.setOf(List.of("auth")), Set.of(Priority.HIGH))).containsExactly(login);
        assertThat(board.search(null, Label.setOf(List.of("auth")), Set.of(Priority.LOW))).containsExactly(api);
        assertThat(board.search("実装", Label.setOf(List.of("auth")), Set.of(Priority.URGENT))).isEmpty();
        assertThat(board.search(null, null, null)).hasSize(3);
    }

    @Test
    @DisplayName("6.3: restore は順序・版数・ID をそのまま復元する")
    void restoreKeepsOrderAndVersion() {
        Card card = board.addCard(todo, "A", null, Priority.HIGH, List.of("ui"), "tanaka",
                LocalDate.parse("2026-12-20"));

        Board restored = Board.restore(board.id(), board.name(), board.version(),
                board.updatedAt(), board.columns());

        assertThat(restored.version()).isEqualTo(board.version());
        assertThat(restored.columns()).extracting(Column::title).containsExactly("未着手", "進行中", "完了");
        assertThat(restored.card(card.id())).isPresent();
        assertThat(restored.card(card.id()).orElseThrow().dueDate()).isEqualTo(LocalDate.parse("2026-12-20"));
    }

    @Test
    @DisplayName("6.3: 復元時に列 ID 重複は VALIDATION")
    void restoreRejectsDuplicateColumnIds() {
        Card card = board.addCard(todo, "A", null, null, List.of(), null, null);
        List<Column> corrupted = List.of(
                Column.restore(todo, "未着手", 0, List.of(card)),
                Column.restore(todo, "進行中", 0, List.of()));

        assertThatThrownBy(() -> Board.restore(board.id(), "My Board", 1L, Instant.now(), corrupted))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("4.2: normalizeIndex は負値を拒否し size 超を丸める")
    void normalizeIndexBounds() {
        assertThat(Board.normalizeIndex(5, 2)).isEqualTo(2);
        assertThat(Board.normalizeIndex(1, 2)).isEqualTo(1);
        assertThatThrownBy(() -> Board.normalizeIndex(-1, 0)).isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("F9: 変更のたびに版数が単調増加する")
    void versionIsMonotonic() {
        long before = board.version();
        board.addColumn("Review", 0, 3);
        board.addCard(todo, "A", null, null, List.of(), null, null);
        board.renameColumn(todo, "Todo");
        assertThat(board.version()).isEqualTo(before + 3);
        assertThat(board.updatedAt()).isAfterOrEqualTo(Instant.parse("2026-12-13T00:00:00Z"));
    }
}


