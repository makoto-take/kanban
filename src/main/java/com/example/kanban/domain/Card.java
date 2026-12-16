package com.example.kanban.domain;

import com.example.kanban.domain.exception.ValidationException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * カード（変更可能エンティティ）。詳細設計 4.1 / 4.3。
 *
 * <p>Spring・Jackson どちらにも依存しない純 POJO。JSON 入出力は DTO 経由で行う（6.3）。
 */
public final class Card {

    public static final int TITLE_MAX_LENGTH = 200;
    public static final int DESCRIPTION_MAX_LENGTH = 4000;
    public static final int ASSIGNEE_MAX_LENGTH = 100;

    private final CardId id;
    private final Instant createdAt;
    private final Set<Label> labels = new LinkedHashSet<>();

    private Instant updatedAt;
    private String title;
    private String description;
    private Priority priority;
    private String assignee;
    private LocalDate dueDate;
    private CardSource source;

    private Card(CardId id, Instant createdAt, Instant updatedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        this.priority = Priority.NONE;
    }

    /** 新規カード生成（F2）。 */
    public static Card create(String title,
                              String description,
                              Priority priority,
                              Collection<String> labelNames,
                              String assignee,
                              LocalDate dueDate,
                              Instant now) {
        return create(CardId.random(), title, description, priority, labelNames, assignee, dueDate, now);
    }

    public static Card create(CardId id,
                              String title,
                              String description,
                              Priority priority,
                              Collection<String> labelNames,
                              String assignee,
                              LocalDate dueDate,
                              Instant now) {
        Card card = new Card(id, now, now);
        card.apply(title, description, priority, labelNames, assignee, dueDate);
        return card;
    }

    /** 永続化からの復元（不正データは {@link ValidationException}）。 */
    public static Card restore(CardId id,
                               String title,
                               String description,
                               Priority priority,
                               List<String> labelNames,
                               String assignee,
                               LocalDate dueDate,
                               Instant createdAt,
                               Instant updatedAt) {
        return restore(id, title, description, priority, labelNames, assignee, dueDate, createdAt, updatedAt, null);
    }

    /** 外部参照（{@link CardSource}）付きで復元する（Redmine インポート済みカードなど）。 */
    public static Card restore(CardId id,
                               String title,
                               String description,
                               Priority priority,
                               List<String> labelNames,
                               String assignee,
                               LocalDate dueDate,
                               Instant createdAt,
                               Instant updatedAt,
                               CardSource source) {
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        Card card = new Card(id, createdAt, updatedAt);
        card.apply(title, description, priority, labelNames, assignee, dueDate);
        card.source = source;
        return card;
    }

    /** 検証しつつ全フィールドを受け取る。空文字は null（＝未設定）として正規化する。 */
    public void apply(String title,
                      String description,
                      Priority priority,
                      Collection<String> labelNames,
                      String assignee,
                      LocalDate dueDate) {
        this.title = requireTitle(title);
        this.description = blankToNull(description);
        if (this.description != null && this.description.length() > DESCRIPTION_MAX_LENGTH) {
            throw new ValidationException(
                    "description must be at most " + DESCRIPTION_MAX_LENGTH + " characters");
        }
        this.priority = priority == null ? Priority.NONE : priority;
        this.assignee = blankToNull(assignee);
        if (this.assignee != null && this.assignee.length() > ASSIGNEE_MAX_LENGTH) {
            throw new ValidationException(
                    "assignee must be at most " + ASSIGNEE_MAX_LENGTH + " characters");
        }
        this.dueDate = dueDate;
        this.labels.clear();
        this.labels.addAll(Label.setOf(labelNames));
    }

    /** 更新時刻を更新する（F3 等の適用後に呼ぶ）。 */
    public void touch(Instant now) {
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    public CardId id() {
        return id;
    }

    public String title() {
        return title;
    }

    public String description() {
        return description;
    }

    public Priority priority() {
        return priority;
    }

    /** ラベル（挿入順を保つ防御的コピー。{@code labelNames()} と同じ順で反復できる）。 */
    public Set<Label> labels() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(labels));
    }

    public List<String> labelNames() {
        return labels.stream().map(Label::name).toList();
    }

    public String assignee() {
        return assignee;
    }

    public LocalDate dueDate() {
        return dueDate;
    }

    public Instant createdAt() {
        return createdAt;
    }

    /** 外部システム参照（未設定なら {@code null}）。Redmine 連携では {@link CardSource#REDMINE}。 */
    public CardSource source() {
        return source;
    }

    /** 外部参照を張り替える（インポートの再取り込み・手動リンク）。{@code null} は解除。 */
    public void attachSource(CardSource source) {
        this.source = source;
    }

    public void clearSource() {
        this.source = null;
    }

    /** 参照付きで外部システム由来の更新を適用する（既存カードの列・順序は変えない）。 */
    public boolean sameSource(CardSource other) {
        return source != null && other != null && source.equals(other);
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    /**
     * 検索条件に合致するか。q はタイトル・説明の部分一致（大小無視）、
     * ラベルは指定内のいずれか、優先度は指定内のいずれか（条件間は AND、F7）。
     */
    public boolean matches(String query, Set<Label> requiredLabels, Set<Priority> priorities) {
        if (query != null && !query.isBlank()) {
            String needle = query.trim().toLowerCase(Locale.ROOT);
            boolean hit = title.toLowerCase(Locale.ROOT).contains(needle)
                    || (description != null && description.toLowerCase(Locale.ROOT).contains(needle));
            if (!hit) {
                return false;
            }
        }
        if (requiredLabels != null && !requiredLabels.isEmpty()
                && requiredLabels.stream().noneMatch(labels::contains)) {
            return false;
        }
        if (priorities != null && !priorities.isEmpty() && !priorities.contains(priority)) {
            return false;
        }
        return true;
    }

    private static String requireTitle(String raw) {
        String trimmed = blankToNull(raw);
        if (trimmed == null) {
            throw new ValidationException("title must not be blank");
        }
        if (trimmed.length() > TITLE_MAX_LENGTH) {
            throw new ValidationException("title must be at most " + TITLE_MAX_LENGTH + " characters");
        }
        return trimmed;
    }

    private static String blankToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Override
    public String toString() {
        return "Card[" + id + ", " + title + "]";
    }
}
