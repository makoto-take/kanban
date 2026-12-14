package com.example.kanban.domain.exception;

import com.example.kanban.domain.ColumnId;

/** 列の WIP 上限超過（HTTP 409 / code {@code WIP_LIMIT_EXCEEDED}、F6）。 */
public class WipLimitException extends DomainException {

    private static final long serialVersionUID = 1L;

    private final ColumnId columnId;
    private final int wipLimit;
    private final int currentCount;

    public WipLimitException(ColumnId columnId, int wipLimit, int currentCount) {
        super("WIP limit " + wipLimit + " exceeded");
        this.columnId = columnId;
        this.wipLimit = wipLimit;
        this.currentCount = currentCount;
    }

    public ColumnId columnId() {
        return columnId;
    }

    public int wipLimit() {
        return wipLimit;
    }

    public int currentCount() {
        return currentCount;
    }
}
