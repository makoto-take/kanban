package com.example.kanban.domain.exception;

/** ドメイン側の検証失敗（HTTP 400 / code {@code VALIDATION}）。 */
public class ValidationException extends DomainException {

    private static final long serialVersionUID = 1L;

    public ValidationException(String message) {
        super(message);
    }
}
