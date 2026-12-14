package com.example.kanban.domain.exception;

/** ドメイン層が送出する例外の基底。Web 層で ProblemDetail + code に変換する（F10）。 */
public abstract class DomainException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    protected DomainException(String message) {
        super(message);
    }

    protected DomainException(String message, Throwable cause) {
        super(message, cause);
    }
}
