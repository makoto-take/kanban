package com.example.kanban.domain;

import com.example.kanban.domain.exception.ValidationException;
import com.example.kanban.domain.exception.WipLimitException;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 列（ステータス）。カードの並び順は {@code List} の添字そのもの（詳細設計 4.2）。
 *
 * <p>{@code wipLimit == 0} は無制限を意味する（F6）。
 */
public final class Column {

    public static final int TITLE_MAX_LENGTH = 100;
    public static final int WIP_LIMIT_MAX = 100;

    private final ColumnId id;
    private final List<Card> cards = new ArrayList<>();

    private String title;
    private int wipLimit;

    private Column(ColumnId id, String title, int wipLimit) {
        this.id = Objects.requireNonNull(id, "id");
        rename(title);
        changeWipLimit(wipLimit);
    }

    public static Column create(String title, int wipLimit) {
        return new Column(ColumnId.random(), title, wipLimit);
    }

    public static Column create(ColumnId id, String title, int wipLimit) {
        return new Column(id, title, wipLimit);
    }

    /** 永続化からの復元。カード順はファイル内の順序を保持する。 */
    public static Column restore(ColumnId id, String title, int wipLimit, List<Card> cards) {
        Column column = new Column(id, title, wipLimit);
        if (cards != null) {
            column.cards.addAll(cards);
        }
        return column;
    }

    /** 同状態のディープコピーを返す（サービス層の変更前スナップショット用）。 */
    public Column copy() {
        List<Card> copiedCards = new ArrayList<>(cards.size());
        for (Card card : cards) {
            copiedCards.add(card.copy());
        }
        return restore(id, title, wipLimit, copiedCards);
    }

    public ColumnId id() {
        return id;
    }

    public String title() {
        return title;
    }

    public int wipLimit() {
        return wipLimit;
    }

    /** 防御的コピー。ドメイン外部が列内の順序を書き換えることはできない。 */
    public List<Card> cards() {
        return List.copyOf(cards);
    }

    public int size() {
        return cards.size();
    }

    public Optional<Card> card(CardId cardId) {
        return cards.stream().filter(c -> c.id().equals(cardId)).findFirst();
    }

    /** カードの添字。見つからなければ -1。 */
    public int indexOf(CardId cardId) {
        for (int i = 0; i < cards.size(); i++) {
            if (cards.get(i).id().equals(cardId)) {
                return i;
            }
        }
        return -1;
    }

    /** 名称変更（4.3: 重複チェックは {@link Board} 側で実施）。 */
    public void rename(String newTitle) {
        String trimmed = newTitle == null ? "" : newTitle.trim();
        if (trimmed.isEmpty()) {
            throw new ValidationException("column title must not be blank");
        }
        if (trimmed.length() > TITLE_MAX_LENGTH) {
            throw new ValidationException("column title must be at most " + TITLE_MAX_LENGTH + " characters");
        }
        this.title = trimmed;
    }

    public void changeWipLimit(int newWipLimit) {
        if (newWipLimit < 0 || newWipLimit > WIP_LIMIT_MAX) {
            throw new ValidationException("wipLimit must be between 0 and " + WIP_LIMIT_MAX);
        }
        this.wipLimit = newWipLimit;
    }

    /** この列にカードを {@code additional} 枚追加できるか（F6）。{@code force} 判定は呼び出し側の責務。 */
    public void assertCanAccept(int additional) {
        if (wipLimit > 0 && cards.size() + additional > wipLimit) {
            throw new WipLimitException(id, wipLimit, cards.size());
        }
    }

    /** 末尾または {@code index} 位置にカードを追加する。{@code index > size} は末尾へ丸める（4.2）。 */
    public void addCard(Card card, int index) {
        Objects.requireNonNull(card, "card");
        int normalized = Board.normalizeIndex(index, cards.size());
        cards.add(normalized, card);
    }

    public boolean removeCard(CardId cardId) {
        return cards.removeIf(c -> c.id().equals(cardId));
    }

    @Override
    public String toString() {
        return "Column[" + id + ", " + title + ", wipLimit=" + wipLimit + ", cards=" + cards.size() + "]";
    }
}
