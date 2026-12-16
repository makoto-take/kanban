package com.example.kanban.redmine;

/**
 * Redmine へ到達できない、または想定外の応答だった。HTTP 502 {@code REDMINE_UNAVAILABLE}。
 *
 * <p>API キーはメッセージに含めない（レスポンスへ載るため）。
 */
public class RedmineUnavailableException extends RedmineException {

    private static final long serialVersionUID = 1L;

    private final Integer upstreamStatus;

    public RedmineUnavailableException(String message) {
        this(message, null, null);
    }

    public RedmineUnavailableException(String message, Throwable cause) {
        this(message, null, cause);
    }

    public RedmineUnavailableException(String message, Integer upstreamStatus, Throwable cause) {
        super(message, cause);
        this.upstreamStatus = upstreamStatus;
    }

    /** Redmine が返した HTTP ステータス（通信失敗などは {@code null}）。 */
    public Integer upstreamStatus() {
        return upstreamStatus;
    }
}
