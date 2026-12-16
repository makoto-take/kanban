package com.example.kanban.redmine;

import com.example.kanban.application.dto.ExternalImportCommand;
import com.example.kanban.domain.Card;
import com.example.kanban.domain.CardSource;
import com.example.kanban.domain.Label;
import com.example.kanban.domain.Priority;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Redmine 課題 → 取り込み指示の変換（列・優先度マッピング、検証上限への切り詰め）。 */
class RedmineImportMapperTest {

    private static RedmineProperties properties(Map<String, String> statusColumns,
                                                Map<String, String> priorityMapping,
                                                String importLabel) {
        return new RedmineProperties(
                true, "https://redmine.example.com/", "secret-key", "proj-a", importLabel,
                50, 25, Duration.ofSeconds(3), Duration.ofSeconds(10),
                statusColumns, priorityMapping, false, true, null, null);
    }

    private static final RedmineProperties DEFAULTS = properties(
            Map.of("新規", "未着手", "In Progress", "進行中", "Closed", "完了"),
            Map.of("即時対応", "URGENT", "高", "HIGH", "Low", "LOW"),
            "redmine");

    private final RedmineImportMapper mapper = new RedmineImportMapper(DEFAULTS);

    private static RedmineIssue issue(String status, String priority, String subject, String tracker) {
        return new RedmineIssue(123, "基盤開発", tracker, status, priority, subject, "本文",
                "Tanaka Taro", LocalDate.parse("2026-12-20"), null, false);
    }

    @Test
    @DisplayName("外部参照・列・優先度・ラベル・担当・締切をまとめて変換する")
    void mapsIssueToCommand() {
        ExternalImportCommand command = mapper.toCommand(issue("新規", "高", "ログイン画面の実装", "チケット"), null);

        assertThat(command.source())
                .isEqualTo(new CardSource("redmine", "123", "https://redmine.example.com/issues/123"));
        assertThat(command.columnTitle()).isEqualTo("未着手");
        assertThat(command.title()).isEqualTo("ログイン画面の実装");
        assertThat(command.priority()).isEqualTo(Priority.HIGH);
        assertThat(command.labels()).containsExactly("redmine", "チケット");
        assertThat(command.assignee()).isEqualTo("Tanaka Taro");
        assertThat(command.dueDate()).isEqualTo(LocalDate.parse("2026-12-20"));
        assertThat(command.description()).contains("Redmine #123").contains("status: 新規");
    }

    @Test
    @DisplayName("列はリクエスト指定が設定より優先される（プレビューからの手動選択）")
    void columnOverrideWins() {
        assertThat(mapper.toCommand(issue("新規", "高", "A", null), " レビュー ").columnTitle()).isEqualTo("レビュー");
    }

    @Test
    @DisplayName("ステータスが未登録なら列指定なし（＝既定列）。大小違いでは一致する")
    void unknownStatusFallsBackToDefaultColumn() {
        assertThat(mapper.toCommand(issue("in progress", "高", "A", null), null).columnTitle()).isEqualTo("進行中");
        assertThat(mapper.toCommand(issue("フィードバック待ち", "高", "A", null), null).columnTitle()).isNull();
    }

    @Test
    @DisplayName("優先度: 設定マッピング → 名称ヒューリスティック → MEDIUM")
    void resolvesPriority() {
        assertThat(mapper.priority(issue("新規", "即時対応", "A", null))).isEqualTo(Priority.URGENT);
        assertThat(mapper.priority(issue("新規", "Urgent", "A", null))).isEqualTo(Priority.URGENT);
        assertThat(mapper.priority(issue("新規", "Lowest", "A", null))).isEqualTo(Priority.LOW);
        assertThat(mapper.priority(issue("新規", "Highest", "A", null))).isEqualTo(Priority.URGENT);
        assertThat(mapper.priority(issue("新規", "Normal", "A", null))).isEqualTo(Priority.MEDIUM);
        assertThat(mapper.priority(issue("新規", null, "A", null))).isEqualTo(Priority.NONE);
    }
    @Test
    @DisplayName("検証上限（title 200 / description 4000 / assignee 100 / label 50・8）へ切り詰める")
    void clampsToDomainLimits() {
        RedmineIssue oversized = new RedmineIssue(
                9, "p", "T".repeat(80), "新規", "高", "S".repeat(500), "D".repeat(9000),
                "A".repeat(300), null, null, false);

        ExternalImportCommand command = mapper.toCommand(oversized, null);

        assertThat(command.title()).hasSize(Card.TITLE_MAX_LENGTH);
        assertThat(command.description()).hasSize(Card.DESCRIPTION_MAX_LENGTH);
        assertThat(command.assignee()).hasSize(Card.ASSIGNEE_MAX_LENGTH);
        assertThat(command.labels()).hasSizeLessThanOrEqualTo(Label.MAX_PER_CARD);
        command.labels().forEach(label -> assertThat(label).hasSizeLessThanOrEqualTo(Label.MAX_NAME_LENGTH));
    }

    @Test
    @DisplayName("subject 欠損時は 'Redmine #id' をタイトルにする（タイトル必須 F2 を守る）")
    void subjectFallback() {
        RedmineIssue noSubject = new RedmineIssue(456, "p", null, "新規", null, "   ", null,
                null, null, null, false);

        ExternalImportCommand command = mapper.toCommand(noSubject, null);

        assertThat(command.title()).isEqualTo("Redmine #456");
        assertThat(command.description()).contains("Redmine #456");
    }

    @Test
    @DisplayName("既定ラベルを空にすればラベルを付けない。Redmine 側の同名ラベルは畳まる")
    void labelsAreOptional() {
        RedmineImportMapper bare = new RedmineImportMapper(properties(Map.of(), Map.of(), ""));

        assertThat(bare.labels(issue("新規", "高", "A", "チケット"))).containsExactly("チケット");
        assertThat(bare.labels(issue("新規", "高", "A", "REDMINE"))).containsExactly("redmine");
    }

    @Test
    @DisplayName("issueUrlTemplate があればそれを使う（URL 形式が違う Redmine でも参照を残せる）")
    void customIssueUrlTemplate() {
        RedmineProperties custom = new RedmineProperties(
                true, "https://redmine.example.com", "k", null, "redmine", 50, 25,
                Duration.ofSeconds(3), Duration.ofSeconds(10), Map.of(), Map.of(), false, true,
                "https://redmine.example.com/redmine/issues/{id}", null);

        String url = new RedmineImportMapper(custom)
                .toCommand(issue("新規", "高", "A", null), null).source().url();

        assertThat(url).isEqualTo("https://redmine.example.com/redmine/issues/123");
    }

    @Test
    @DisplayName("連携未設定（URL なし）でも source は作れる（webhook は API キー不要で動く）")
    void worksWithoutBaseUrl() {
        RedmineProperties unconfigured = new RedmineProperties(
                false, null, null, null, "redmine", 50, 25,
                Duration.ofSeconds(3), Duration.ofSeconds(10), Map.of(), Map.of(), false, true, null, null);

        ExternalImportCommand command = new RedmineImportMapper(unconfigured)
                .toCommand(issue("新規", "高", "A", null), null);

        assertThat(command.source().isRedmine()).isTrue();
        assertThat(command.source().url()).isNull();
    }

    @Test
    @DisplayName("ラベル名の上限（50 文字）超過は切り詰め、Redmine の過剰な名前でも壊れない")
    void labelNamesAreClamped() {
        RedmineProperties longNames = properties(Map.of(), Map.of(), "l".repeat(70));

        List<String> labels = new RedmineImportMapper(longNames)
                .labels(issue("新規", "高", "A", "t".repeat(80)));

        assertThat(labels).containsExactly(
                "l".repeat(Label.MAX_NAME_LENGTH), "t".repeat(Label.MAX_NAME_LENGTH));
    }
}

