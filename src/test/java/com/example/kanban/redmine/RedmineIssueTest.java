package com.example.kanban.redmine;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Redmine REST API ペイロードの解析（フィールド欠損・null 吸収、ID 一致検索）。 */
class RedmineIssueTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private JsonNode tree(String json) {
        return jsonMapper.readTree(json);
    }

    @Test
    @DisplayName("標準的な課題ペイロードを全て読み出す")
    void parsesFullIssue() {
        JsonNode node = tree("""
                {
                  "id": 123,
                  "project": {"id": 5, "name": "基盤開発"},
                  "tracker": {"id": 2, "name": "チケット"},
                  "status": {"id": 1, "name": "新規", "is_closed": false},
                  "priority": {"id": 4, "name": "高"},
                  "subject": " ログイン画面の実装 ",
                  "description": "フォーム検証を入れる",
                  "assigned_to": {"id": 8, "name": "Tanaka Taro"},
                  "due_date": "2026-12-20",
                  "updated_on": "2026-12-13T09:24:11Z"
                }
                """);

        RedmineIssue issue = RedmineIssue.from(node);

        assertThat(issue.id()).isEqualTo(123);
        assertThat(issue.project()).isEqualTo("基盤開発");
        assertThat(issue.tracker()).isEqualTo("チケット");
        assertThat(issue.status()).isEqualTo("新規");
        assertThat(issue.priority()).isEqualTo("高");
        assertThat(issue.subject()).isEqualTo("ログイン画面の実装");
        assertThat(issue.description()).isEqualTo("フォーム検証を入れる");
        assertThat(issue.assignee()).isEqualTo("Tanaka Taro");
        assertThat(issue.dueDate()).isEqualTo(LocalDate.parse("2026-12-20"));
        assertThat(issue.updatedAt()).isEqualTo(Instant.parse("2026-12-13T09:24:11Z"));
        assertThat(issue.closed()).isFalse();
    }

    @Test
    @DisplayName("Redmine はプロジェクトごとにフィールドを欠落させるので、欠損・null・不正日時は null に寄せる")
    void toleratesMissingFields() {
        RedmineIssue issue = RedmineIssue.from(tree("""
                {"id": 7, "subject": "A",
                 "project": null, "assigned_to": null, "due_date": "", "updated_on": "not-a-date",
                 "status": {"name": "Closed", "is_closed": true}}
                """));

        assertThat(issue.project()).isNull();
        assertThat(issue.tracker()).isNull();
        assertThat(issue.priority()).isNull();
        assertThat(issue.assignee()).isNull();
        assertThat(issue.dueDate()).isNull();
        assertThat(issue.updatedAt()).isNull();
        assertThat(issue.closed()).isTrue();
    }

    @Test
    @DisplayName("id が無いペイロードは RedmineUnavailableException（取り込みを続けられる形にしない）")
    void rejectsIssueWithoutId() {
        assertThatThrownBy(() -> RedmineIssue.from(tree("{\"subject\":\"A\"}")))
                .isInstanceOf(RedmineUnavailableException.class);
    }

    @Test
    @DisplayName("検索一致: 本文・課題番号・#123・トラッカー名。大文字小文字は無視")
    void matchesKeywords() {
        RedmineIssue issue = RedmineIssue.from(tree("""
                {"id": 123, "subject": "Login Screen", "tracker": {"name": "Bug"},
                 "project": {"name": "Web"}, "description": "OAuth を入れる"}
                """));

        assertThat(issue.matches(null)).isTrue();
        assertThat(issue.matches("  ")).isTrue();
        assertThat(issue.matches("login screen")).isTrue();
        assertThat(issue.matches("oauth")).isTrue();
        assertThat(issue.matches("#123")).isTrue();
        assertThat(issue.matches("123")).isTrue();
        assertThat(issue.matches("bug")).isTrue();
        assertThat(issue.matches("web")).isTrue();
        assertThat(issue.matches("不存在")).isFalse();
        assertThat(issue.matches("#124")).isFalse();
    }
}
