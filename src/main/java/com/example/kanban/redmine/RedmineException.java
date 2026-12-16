package com.example.kanban.redmine;

/** Redmine 連携で起きた問題の基底例外（Web 層が ProblemDetail へ変換する）。 */
public class RedmineException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public RedmineException(String message) {
        super(message);
    }

    public RedmineException(String message, Throwable cause) {
        super(message, cause);
    }
}
