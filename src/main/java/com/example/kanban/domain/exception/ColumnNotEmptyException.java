package com.example.kanban.domain.exception;

import com.example.kanban.domain.ColumnId;

/**
 * 非空の列を移管先なしで削除しようとした（HTTP 409 / code {@code COLUMN_NOT_EMPTY}、F5）。
 *
 * <p>設計書のエラー表に無かったため、{@code reassignTo} 未指定のケースを明示的に区別する code として追加した。
 */
public class ColumnNotEmptyException extends DomainException {

    private static final long serialVersionUID = 1L;

    private final ColumnId columnId;
    private final int cardCount;

    public ColumnNotEmptyException(ColumnId columnId, int cardCount) {
        super("column still holds " + cardCount + " card(s); specify reassignTo");
        this.columnId = columnId;
        this.cardCount = cardCount;
    }

    public ColumnId columnId() {
        return columnId;
    }

    public int cardCount() {
        return cardCount;
    }
}
