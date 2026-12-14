package com.example.kanban.domain.exception;

import com.example.kanban.domain.ColumnId;

/** 唯一の列を削除しようとした（HTTP 409 / code {@code LAST_COLUMN}、F5）。 */
public class LastColumnException extends DomainException {

    private static final long serialVersionUID = 1L;

    private final ColumnId columnId;

    public LastColumnException(ColumnId columnId) {
        super("a board must keep at least one column");
        this.columnId = columnId;
    }

    public ColumnId columnId() {
        return columnId;
    }
}
