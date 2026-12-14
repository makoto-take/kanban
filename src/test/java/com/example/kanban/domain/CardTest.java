package com.example.kanban.domain;

import com.example.kanban.domain.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 詳細設計 M1: {@link Card} の検証と検索一致（F2 / F7）。 */
class CardTest {

    private static final Instant NOW = Instant.parse("2026-12-13T09:00:00Z");

    private Card card(String title, String description, Priority priority, List<String> labels) {
        return Card.create(title, description, priority, labels, null, null, NOW);
    }

    @Test
    @DisplayName("F2: タイトルは trim して保持。空白のみは VALIDATION")
    void titleIsTrimmedAndRequired() {
        Card created = card("  ログイン画面  ", null, null, List.of());
        assertThat(created.title()).isEqualTo("ログイン画面");
        assertThat(created.priority()).isEqualTo(Priority.NONE);

        assertThatThrownBy(() -> card("   ", null, null, List.of())).isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("4.3: タイトル 200 文字超限・説明 4000 文字超限は VALIDATION")
    void lengthsAreCapped() {
        assertThatThrownBy(() -> card("x".repeat(Card.TITLE_MAX_LENGTH + 1), null, null, List.of()))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> card("ok", "d".repeat(Card.DESCRIPTION_MAX_LENGTH + 1), null, List.of()))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("4.1: ラベルは正規化（trim + 小文字化）され重複除去。8 件超限は VALIDATION")
    void labelsAreNormalized() {
        Card created = card("A", null, null, List.of(" UI ", "ui", "Auth"));
        assertThat(created.labelNames()).containsExactly("ui", "auth");
        assertThat(created.labels()).extracting(Label::name).containsExactly("ui", "auth");

        List<String> tooMany = IntStream.rangeClosed(1, Label.MAX_PER_CARD + 1)
                .mapToObj(index -> "label-" + index)
                .toList();
        assertThatThrownBy(() -> card("A", null, null, tooMany)).isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("F3: 空文字は null（未設定）として正規化する")
    void blankBecomesNull() {
        Card created = card("A", "  ", null, List.of());
        created.apply("A", "desc", Priority.HIGH, List.of("ui"), "tanaka", LocalDate.parse("2026-12-20"));
        assertThat(created.description()).isEqualTo("desc");

        created.apply("A", "", Priority.HIGH, List.of("ui"), "  ", null);
        assertThat(created.description()).isNull();
        assertThat(created.assignee()).isNull();
    }

    @Test
    @DisplayName("F7: q はタイトル・説明の部分一致（大小無視）")
    void matchesQueryCaseInsensitively() {
        Card created = card("Login Screen", "フォーム検証を入れる", Priority.LOW, List.of("UI"));

        assertThat(created.matches("login", Set.of(), Set.of())).isTrue();
        assertThat(created.matches("検証", Set.of(), Set.of())).isTrue();
        assertThat(created.matches("存在しない", Set.of(), Set.of())).isFalse();
        assertThat(created.matches(null, Set.of(), Set.of())).isTrue();
        assertThat(created.matches("   ", Set.of(), Set.of())).isTrue();
    }

    @Test
    @DisplayName("F7: label / priority は集合内 OR・条件間 AND")
    void matchesLabelAndPriority() {
        Card created = card("A", null, Priority.HIGH, List.of("ui", "auth"));

        assertThat(created.matches(null, Label.setOf(List.of("UI")), Set.of())).isTrue();
        assertThat(created.matches(null, Label.setOf(List.of("ui", "infra")), Set.of())).isTrue();
        assertThat(created.matches(null, Label.setOf(List.of("infra")), Set.of())).isFalse();
        assertThat(created.matches(null, Set.of(), Set.of(Priority.HIGH, Priority.URGENT))).isTrue();
        assertThat(created.matches(null, Set.of(), Set.of(Priority.LOW))).isFalse();
        assertThat(created.matches(null, Label.setOf(List.of("ui")), Set.of(Priority.LOW))).isFalse();
    }

    @Test
    @DisplayName("4.1: 優先度は大小無視で解釈。不正値は VALIDATION")
    void priorityParsing() {
        assertThat(Priority.from("high")).isEqualTo(Priority.HIGH);
        assertThat(Priority.from(null)).isEqualTo(Priority.NONE);
        assertThat(Priority.from("")).isEqualTo(Priority.NONE);
        assertThatThrownBy(() -> Priority.from("asap")).isInstanceOf(ValidationException.class);
        assertThat(Priority.HIGH.rank()).isGreaterThan(Priority.MEDIUM.rank());
    }

    @Test
    @DisplayName("6.3: restore は createdAt / updatedAt をそのまま復元する")
    void restoreKeepsTimestamps() {
        Instant created = NOW.minusSeconds(3600);
        Card restored = Card.restore(CardId.random(), "A", "d", Priority.LOW, List.of("ui"),
                "tanaka", LocalDate.parse("2026-12-20"), created, NOW);

        assertThat(restored.createdAt()).isEqualTo(created);
        assertThat(restored.updatedAt()).isEqualTo(NOW);
        assertThat(restored.labelNames()).containsExactly("ui");
    }
}
