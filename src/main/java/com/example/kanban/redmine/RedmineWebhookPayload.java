package com.example.kanban.redmine;

import tools.jackson.databind.JsonNode;

/**
 * Redmine Webhook（Issue Hook）のペイロード。
 *
 * <p>Redmine は {@code { "event": "issue_updated", "issue": { ... } }} を送出する。
 * {@code issue} は {@code /issues.json} と同じ形のため {@link RedmineIssue#from(JsonNode)} を再利用する。
 */
public record RedmineWebhookPayload(String event, RedmineIssue issue) {

    public static RedmineWebhookPayload from(JsonNode root) {
        if (root == null || root.isNull() || root.isMissingNode()) {
            throw new RedmineUnavailableException("redmine webhook payload was empty");
        }
        JsonNode issue = root.path("issue");
        if (issue.isMissingNode() || issue.isNull()) {
            throw new RedmineUnavailableException("redmine webhook payload has no issue object");
        }
        String event = root.path("event").asText("");
        return new RedmineWebhookPayload(event.isBlank() ? "issue_updated" : event, RedmineIssue.from(issue));
    }
}
