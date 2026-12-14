package com.example.kanban.domain;

import com.example.kanban.domain.exception.ValidationException;
import com.example.kanban.domain.exception.WipLimitException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 詳細設計 M1: {@link Column} の順序・WIP 検証（F6 / 4.2）。 */
class ColumnTest {

    private Card card(String title) {
        return Card.create(title, null, Priority.NONE, List.of(), null, null, Instant.now());
    }

    @Test
    @DisplayName("4.2: 追加位置は添字。size 超は末尾へ丸める")
    void addCardClampsIndex() {
        Column column = Column.create("未着手", 0);
        Card a = card("A");
        Card c = card("C");
        Card b = card("B");
        column.addCard(a, 0);
        column.addCard(c, 99);
        column.addCard(b, 1);

        assertThat(column.cards()).extracting(Card::title).containsExactly("A", "B", "C");
        assertThat(column.indexOf(c.id())).isEqualTo(2);
        assertThat(column.indexOf(card("ghost").id())).isEqualTo(-1);
    }

    @Test
    @DisplayName("F6: wipLimit = 0 は無制限。超限は WipLimitException（列 ID と上限を保持）")
    void wipLimitEnforcement() {
        Column column = Column.create("進行中", 2);
        column.assertCanAccept(2);
        column.addCard(card("A"), 0);
        column.addCard(card("B"), 1);

        assertThatThrownBy(() -> column.assertCanAccept(1))
                .isInstanceOf(WipLimitException.class)
                .satisfies(ex -> {
                    WipLimitException wip = (WipLimitException) ex;
                    assertThat(wip.columnId()).isEqualTo(column.id());
                    assertThat(wip.wipLimit()).isEqualTo(2);
                    assertThat(wip.currentCount()).isEqualTo(2);
                });

        Column unlimited = Column.create("完了", 0);
        for (int i = 0; i < 50; i++) {
            unlimited.addCard(card("c" + i), Integer.MAX_VALUE);
        }
        unlimited.assertCanAccept(50);
        assertThat(unlimited.size()).isEqualTo(50);
    }

    @Test
    @DisplayName("4.3: 列名は必須・100 文字上限、wipLimit は 0..100")
    void columnValidation() {
        assertThatThrownBy(() -> Column.create(" ", 0)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> Column.create("x".repeat(Column.TITLE_MAX_LENGTH + 1), 0))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> Column.create("ok", -1)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> Column.create("ok", Column.WIP_LIMIT_MAX + 1))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("cards() は非可視コピー（外部から順序を変えられない）")
    void cardsAreDefensivelyCopied() {
        Column column = Column.create("未着手", 0);
        Card first = card("A");
        column.addCard(first, 0);

        List<Card> copy = column.cards();
        assertThatThrownBy(() -> copy.add(card("B"))).isInstanceOf(UnsupportedOperationException.class);

        assertThat(column.size()).isEqualTo(1);
        assertThat(column.cards()).containsExactly(first);
    }

    @Test
    @DisplayName("F3: removeCard は ID で削除（存在しなければ false）")
    void removeCardById() {
        Column column = Column.create("未着手", 0);
        Card a = card("A");
        column.addCard(a, 0);

        assertThat(column.removeCard(a.id())).isTrue();
        assertThat(column.removeCard(a.id())).isFalse();
        assertThat(column.size()).isZero();
    }
}
