package com.example.kanban.domain.exception;

/** 列名の重複（HTTP 409 / code {@code DUPLICATE_COLUMN}、4.3）。 */
public class DuplicateColumnException extends DomainException {

    private static final long serialVersionUID = 1L;

    private final String title;

    public DuplicateColumnException(String title) {
        super("column title already exists: " + title);
        this.title = title;
    }

    public String title() {
        return title;
    }
}
