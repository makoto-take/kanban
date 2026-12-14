package com.example.kanban.domain.exception;

/** 存在しない cardId / columnId を参照した（HTTP 404 / code {@code NOT_FOUND}）。 */
public class NotFoundException extends DomainException {

    private static final long serialVersionUID = 1L;

    public NotFoundException(String message) {
        super(message);
    }
}
