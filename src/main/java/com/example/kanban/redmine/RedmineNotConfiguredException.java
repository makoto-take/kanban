package com.example.kanban.redmine;

/**
 * 連携が未設定（{@code kanban.redmine.base-url} / {@code api-key} 未設定、または {@code enabled: false}）。
 * HTTP 503 {@code REDMINE_NOT_CONFIGURED}。
 */
public class RedmineNotConfiguredException extends RedmineException {

    private static final long serialVersionUID = 1L;

    public RedmineNotConfiguredException() {
        super("redmine integration is not configured (set kanban.redmine.base-url and kanban.redmine.api-key)");
    }

    /** 部分機能（Webhook など）が未設定のため使えない場合。 */
    public RedmineNotConfiguredException(String message) {
        super(message);
    }
}
