package com.example.kanban.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.example.kanban.domain.exception.ColumnNotEmptyException;
import com.example.kanban.domain.exception.DuplicateColumnException;
import com.example.kanban.domain.exception.LastColumnException;
import com.example.kanban.domain.exception.NotFoundException;
import com.example.kanban.domain.exception.OptimisticConflictException;
import com.example.kanban.domain.exception.ValidationException;
import com.example.kanban.domain.exception.WipLimitException;

/**
 * ボード（集約ルート）。詳細設計 4.1 / 4.2 / 4.3。
 *
 * <p>変更を伴うメソッドは必ず最後に {@code touch(now)} を呼び、{@code version} を 1 増やす。
 * Spring・Jackson には依存しない純 POJO。
 */
public final class Board {

    public static final int NAME_MAX_LENGTH = 100;

    private final UUID id;
    private final List<Column> columns = new ArrayList<>();

    private String name;
    private long version;
    private Instant updatedAt;

    /** タイムスタンプ生成に使う時計。既定は UTC。テストでは {@link #withClock(Clock)} で差し替えられる。 */
    private Clock clock = Clock.systemUTC();

    public Board(UUID id, String name, long version, Instant updatedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = requireName(name);
        if (version < 0) {
            throw new ValidationException("version must not be negative");
        }
        this.version = version;
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /** 新規ボード。既定列を並び順どおりに置く（F1）。 */
    public static Board create(UUID id, String name, Collection<String> defaultColumnTitles, Instant now) {
        Board board = new Board(id, name, 0L, now);
        if (defaultColumnTitles != null) {
            for (String title : defaultColumnTitles) {
                board.columns.add(Column.create(title, 0));
            }
            assertColumnIdsUnique(board.columns);
            assertColumnTitlesUnique(board.columns);
        }
        return board;
    }

    /** 空ボード（永続化ファイル不在時にリポジトリが返す。列の seed はサービス側）。 */
    public static Board empty(String name, Instant now) {
        return new Board(UUID.randomUUID(), name, 0L, now);
    }

    /** 永続化からの復元。列順・カード順・版数をそのまま復元する。 */
    public static Board restore(UUID id, String name, long version, Instant updatedAt, List<Column> columns) {
        Board board = new Board(id, name, version, updatedAt);
        if (columns != null) {
            board.columns.addAll(columns);
        }
        assertColumnIdsUnique(board.columns);
        assertColumnTitlesUnique(board.columns);
        assertCardIdsUnique(board.columns);
        return board;
    }

    /** タイムスタンプ生成に使う時計を差し替える（テスト用）。チェーン可能。 */
    public Board withClock(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
        return this;
    }

    /**
     * 同状態（版数含む）のディープコピーを返す。
     * サービス層は変数をこのコピーに先に適用し、保存成功後に原本と差し替える（失敗時は原本が無傷）。
     */
    public Board copy() {
        List<Column> copiedColumns = new ArrayList<>(columns.size());
        for (Column column : columns) {
            copiedColumns.add(column.copy());
        }
        Board copy = restore(id, name, version, updatedAt, copiedColumns);
        copy.clock = this.clock;
        return copy;
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public long version() {
        return version;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public List<Column> columns() {
        return List.copyOf(columns);
    }

    public Optional<Column> column(ColumnId columnId) {
        if (columnId == null) {
            return Optional.empty();
        }
        return columns.stream().filter(c -> c.id().equals(columnId)).findFirst();
    }

    public Optional<Card> card(CardId cardId) {
        if (cardId == null) {
            return Optional.empty();
        }
        return columns.stream()
                .map(c -> c.card(cardId))
                .flatMap(Optional::stream)
                .findFirst();
    }

    /** 列を必須で取得。存在しなければ {@link NotFoundException}（404）。 */
    public Column requireColumn(ColumnId columnId) {
        return column(columnId).orElseThrow(() -> new NotFoundException("column not found: " + columnId));
    }

    /** カードを必須で取得。存在しなければ {@link NotFoundException}（404）。 */
    public Card requireCard(CardId cardId) {
        return card(cardId).orElseThrow(() -> new NotFoundException("card not found: " + cardId));
    }

    public int cardCount() {
        return columns.stream().mapToInt(Column::size).sum();
    }

    /** 絞り込み後のカード一覧（列順 → 列内順。F7）。 */
    public List<Card> search(String q, Set<Label> labels, Set<Priority> priorities) {
        Set<Label> requiredLabels = labels == null ? Set.of() : labels;
        Set<Priority> requiredPriorities = priorities == null ? Set.of() : priorities;
        List<Card> result = new ArrayList<>();
        for (Column column : columns) {
            for (Card card : column.cards()) {
                if (card.matches(q, requiredLabels, requiredPriorities)) {
                    result.add(card);
                }
            }
        }
        return List.copyOf(result);
    }

    /** 使用回数付きラベル一覧用の、出現順を保ったラベル集合（GET /api/labels）。 */
    public List<Label> distinctLabels() {
        Set<Label> all = new LinkedHashSet<>();
        for (Column column : columns) {
            all.addAll(column.cards().stream().flatMap(c -> c.labels().stream()).toList());
        }
        return List.copyOf(all);
    }

    /** {@code expectedVersion} 照合（F9 / 7.）。負値は「検証しない」意味。 */
    public void assertVersion(long expectedVersion) {
        if (expectedVersion >= 0 && expectedVersion != version) {
            throw new OptimisticConflictException(expectedVersion, version);
        }
    }

    /** 添字の正規化。{@code index < 0} は 400、{@code index > size} は末尾へ丸める（4.2）。 */
    static int normalizeIndex(int index, int size) {
        if (index < 0) {
            throw new ValidationException("index must not be negative: " + index);
        }
        return Math.min(index, size);
    }

    private void touch(Instant now) {
        this.version++;
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    /** ボード名の検証（空白不可・上限 {@value #NAME_MAX_LENGTH} 文字）。 */
    private static String requireName(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) {
            throw new ValidationException("board name must not be blank");
        }
        if (trimmed.length() > NAME_MAX_LENGTH) {
            throw new ValidationException("board name must be at most " + NAME_MAX_LENGTH + " characters");
        }
        return trimmed;
    }

    // ---------------------------------------------------------------- カード

    /** カードを列末尾に追加する（F2）。 */
    public Card addCard(ColumnId columnId,
                        String title,
                        String description,
                        Priority priority,
                        Collection<String> labelNames,
                        String assignee,
                        LocalDate dueDate) {
        return addCard(columnId, title, description, priority, labelNames, assignee, dueDate, Integer.MAX_VALUE);
    }

    /** カードを列の {@code index} 位置に追加する。WIP 上限超過は {@link WipLimitException}（F6）。 */
    public Card addCard(ColumnId columnId,
                        String title,
                        String description,
                        Priority priority,
                        Collection<String> labelNames,
                        String assignee,
                        LocalDate dueDate,
                        int index) {
        return addCard(columnId, title, description, priority, labelNames, assignee, dueDate, index, null);
    }

    /** 外部参照（{@link CardSource}）を張ってカードを追加する（Redmine インポートなど）。 */
    public Card addCard(ColumnId columnId,
                        String title,
                        String description,
                        Priority priority,
                        Collection<String> labelNames,
                        String assignee,
                        LocalDate dueDate,
                        int index,
                        CardSource source) {
        Column column = requireColumn(columnId);
        column.assertCanAccept(1);
        Instant now = clock.instant();
        Card card = Card.create(title, description, priority, labelNames, assignee, dueDate, now);
        card.attachSource(source);
        column.addCard(card, normalizeIndex(index, column.size()));
        touch(now);
        return card;
    }

    /** マージ済みの値をカードへ適用する（F3 の PATCH マージはサービス側）。 */
    public Card updateCard(CardId cardId,
                           String title,
                           String description,
                           Priority priority,
                           Collection<String> labelNames,
                           String assignee,
                           LocalDate dueDate) {
        return updateCard(cardId, title, description, priority, labelNames, assignee, dueDate, null, false);
    }

    /**
     * カードの部分更新＋外部参照の張り替え／解除（Redmine 連携）。
     *
     * <p>{@code source} と {@code clearSource} のどちらが効いても版数の進みは 1 回のままとする
     * （1 リクエスト = 1 進捗という F9 の前提を守るため）。
     */
    public Card updateCard(CardId cardId,
                           String title,
                           String description,
                           Priority priority,
                           Collection<String> labelNames,
                           String assignee,
                           LocalDate dueDate,
                           CardSource source,
                           boolean clearSource) {
        Card card = requireCard(cardId);
        Instant now = clock.instant();
        card.apply(title, description, priority, labelNames, assignee, dueDate);
        if (clearSource) {
            card.clearSource();
        } else if (source != null) {
            card.attachSource(source);
        }
        card.touch(now);
        touch(now);
        return card;
    }

    /** カード削除（F3）。存在しない ID は {@link NotFoundException}。 */
    public void removeCard(CardId cardId) {
        Column owner = columnOfCard(cardId);
        owner.removeCard(cardId);
        touch(clock.instant());
    }

    /**
     * 列間移動・列内並び替え（F4 / 4.2）。
     *
     * <p>移動 = remove + add(index)。同列内移動は除去後の添字で判定する。
     * 列をまたぐ場合のみ WIP 上限を検査し、{@code force = true} で検査を省略する（F6）。
     */
    public Card moveCard(CardId cardId, ColumnId targetColumnId, int index, boolean force) {
        Column source = columnOfCard(cardId);
        Column target = requireColumn(targetColumnId);
        Card card = source.card(cardId)
                .orElseThrow(() -> new NotFoundException("card not found: " + cardId));
        boolean crossColumn = !source.id().equals(target.id());
        if (crossColumn && !force) {
            target.assertCanAccept(1);
        }
        // 変更前に index を正規化しておき、検証失敗時にボードを壊さない（同列内は除去後の添字で判定する）。
        int capacity = crossColumn ? target.size() : target.size() - 1;
        int normalized = normalizeIndex(index, capacity);
        source.removeCard(cardId);
        target.addCard(card, normalized);
        Instant now = clock.instant();
        card.touch(now);
        touch(now);
        return card;
    }

    // ------------------------------------------------------- 外部参照（連携）

    /** 外部参照でカードを検索する（取り込みの冪等性判定に使う）。 */
    public Optional<Card> cardBySource(CardSource source) {
        if (source == null) {
            return Optional.empty();
        }
        return columns.stream()
                .flatMap(column -> column.cards().stream())
                .filter(card -> card.sameSource(source))
                .findFirst();
    }

    public Optional<Column> columnByTitle(String title) {
        if (title == null || title.isBlank()) {
            return Optional.empty();
        }
        String needle = title.trim();
        return columns.stream().filter(column -> column.title().equals(needle)).findFirst();
    }

    /**
     * 外部システム（Redmine など）からカードを取り込む（片方向インポート）。
     *
     * <p>判定順:
     * <ol>
     *   <li>{@code source} 一致のカードがあれば、{@code updateExisting = true} のとき内容だけ更新する
     *       （列・順序は動かさない。ユーザーが配置を変えた可能性があるため）</li>
     *   <li>{@code source} 一致のカードがあり {@code updateExisting = false} なら {@link ImportOutcome#SKIPPED}</li>
     *   <li>一致するカードが無ければ新規作成する（作成時のみ WIP 上限を検査する。F6）</li>
     * </ol>
     * WIP 上限超過の {@link WipLimitException} は呼び出し側で捕捉して 1 件だけスキップできる。
     */
    public CardImport importCard(CardSource source,
                                 ColumnId columnId,
                                 String title,
                                 String description,
                                 Priority priority,
                                 Collection<String> labelNames,
                                 String assignee,
                                 LocalDate dueDate,
                                 boolean updateExisting) {
        Objects.requireNonNull(source, "source");
        Optional<Card> existing = cardBySource(source);
        if (existing.isPresent()) {
            if (!updateExisting) {
                return new CardImport(ImportOutcome.SKIPPED, existing.get().id());
            }
            Card card = existing.get();
            card.apply(title, description, priority, mergeImportedLabels(card, labelNames), assignee, dueDate);
            Instant now = clock.instant();
            card.touch(now);
            touch(now);
            return new CardImport(ImportOutcome.UPDATED, card.id());
        }
        Card created = addCard(columnId, title, description, priority, labelNames, assignee, dueDate,
                Integer.MAX_VALUE, source);
        return new CardImport(ImportOutcome.CREATED, created.id());
    }

    /** カードの外部参照を張り替える（{@code null} で解除）。F3 の PATCH から使う。 */
    public Card setCardSource(CardId cardId, CardSource source) {
        Card card = requireCard(cardId);
        if (source == null) {
            card.clearSource();
        } else {
            card.attachSource(source);
        }
        Instant now = clock.instant();
        card.touch(now);
        touch(now);
        return card;
    }

    /** 取り込み由来のラベルを既存ラベルへ重ねる（手で付けたラベルは消さない）。 */
    private static List<String> mergeImportedLabels(Card card, Collection<String> imported) {
        Set<String> merged = new LinkedHashSet<>(card.labelNames());
        if (imported != null) {
            merged.addAll(imported);
        }
        List<String> labels = List.copyOf(merged);
        return labels.size() > Label.MAX_PER_CARD ? labels.subList(0, Label.MAX_PER_CARD) : labels;
    }

    /** 取り込み結果。 */
    public enum ImportOutcome {
        CREATED,
        UPDATED,
        SKIPPED
    }

    /** 1 件の取り込み結果（カード ID は新規作成時は新生成分、既存時は既存分）。 */
    public record CardImport(ImportOutcome outcome, CardId cardId) {
    }

    // ------------------------------------------------------------------- 列

    /** 列の追加（F5）。{@code index} は挿入位置、{@code wipLimit = 0} は無制限。 */
    public Column addColumn(String title, int wipLimit, int index) {
        assertTitleAvailable(title, null);
        Column column = Column.create(title, wipLimit);
        columns.add(normalizeIndex(index, columns.size()), column);
        touch(clock.instant());
        return column;
    }

    /** 列の名称変更（F5）。同名の他列があれば {@link DuplicateColumnException}。 */
    public Column renameColumn(ColumnId columnId, String title) {
        Column column = requireColumn(columnId);
        assertTitleAvailable(title, columnId);
        column.rename(title);
        touch(clock.instant());
        return column;
    }

    /** 列の WIP 上限変更（F6）。 */
    public Column changeColumnWipLimit(ColumnId columnId, int wipLimit) {
        Column column = requireColumn(columnId);
        column.changeWipLimit(wipLimit);
        touch(clock.instant());
        return column;
    }

    /** 列の並び替え（F5）。 */
    public void moveColumn(ColumnId columnId, int index) {
        Column column = requireColumn(columnId);
        columns.remove(column);
        columns.add(normalizeIndex(index, columns.size()), column);
        touch(clock.instant());
    }

    /**
     * 列の削除（F5）。
     *
     * <p>最終列なら {@link LastColumnException}、非空かつ {@code reassignTo} 未指定なら
     * {@link ColumnNotEmptyException}。移管時は移管先列の WIP 上限を検査しない（force 扱い）。
     */
    public void removeColumn(ColumnId columnId, ColumnId reassignTo) {
        Column column = requireColumn(columnId);
        if (columns.size() <= 1) {
            throw new LastColumnException(columnId);
        }
        if (column.size() > 0) {
            if (reassignTo == null) {
                throw new ColumnNotEmptyException(columnId, column.size());
            }
            if (reassignTo.equals(columnId)) {
                throw new ValidationException("reassignTo must differ from the column being deleted");
            }
            Column target = requireColumn(reassignTo);
            for (Card card : column.cards()) {
                column.removeCard(card.id());
                target.addCard(card, target.size());
            }
        }
        columns.remove(column);
        touch(clock.instant());
    }

    // ------------------------------------------------------------ 内部ヘルパー

    private Column columnOfCard(CardId cardId) {
        return columns.stream()
                .filter(c -> c.card(cardId).isPresent())
                .findFirst()
                .orElseThrow(() -> new NotFoundException("card not found: " + cardId));
    }

    private void assertTitleAvailable(String title, ColumnId exceptColumnId) {
        String trimmed = title == null ? "" : title.trim();
        for (Column candidate : columns) {
            if (exceptColumnId != null && candidate.id().equals(exceptColumnId)) {
                continue;
            }
            if (candidate.title().equals(trimmed)) {
                throw new DuplicateColumnException(trimmed);
            }
        }
    }

    private static void assertColumnIdsUnique(List<Column> columns) {
        Set<ColumnId> seen = new HashSet<>();
        for (Column column : columns) {
            if (!seen.add(column.id())) {
                throw new ValidationException("duplicated column id: " + column.id());
            }
        }
    }

    private static void assertColumnTitlesUnique(List<Column> columns) {
        Set<String> seen = new HashSet<>();
        for (Column column : columns) {
            if (!seen.add(column.title())) {
                throw new DuplicateColumnException(column.title());
            }
        }
    }

    private static void assertCardIdsUnique(List<Column> columns) {
        Set<CardId> seen = new HashSet<>();
        for (Column column : columns) {
            for (Card card : column.cards()) {
                if (!seen.add(card.id())) {
                    throw new ValidationException("duplicated card id: " + card.id());
                }
            }
        }
    }


}
