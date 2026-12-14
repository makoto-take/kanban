package com.example.kanban.persistence;

/** 永続化処理の失敗（HTTP 500 / code {@code INTERNAL}、6.2-4）。メモリ上の正は維持する。 */
public class PersistenceException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PersistenceException(String message) {
        super(message);
    }

    public PersistenceException(String message, Throwable cause) {
        super(message, cause);
    }
}
