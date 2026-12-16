package com.example.kanban.redmine;

/** Redmine Webhook のトークン不一致。HTTP 401 {@code REDMINE_UNAUTHORIZED}。 */
public class RedmineUnauthorizedException extends RedmineException {

    private static final long serialVersionUID = 1L;

    public RedmineUnauthorizedException() {
        super("redmine webhook token mismatch");
    }
}
