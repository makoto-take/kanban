package com.example.kanban.application;

import com.example.kanban.application.dto.BoardDto;
import com.example.kanban.application.dto.CardDto;
import com.example.kanban.application.dto.CardSourceDto;
import com.example.kanban.application.dto.ColumnDto;
import com.example.kanban.application.dto.CreateCardRequest;
import com.example.kanban.application.dto.CreateColumnRequest;
import com.example.kanban.application.dto.ExternalImportCommand;
import com.example.kanban.application.dto.ImportSummaryDto;
import com.example.kanban.application.dto.LabelUsageDto;
import com.example.kanban.application.dto.MoveColumnRequest;
import com.example.kanban.application.dto.MoveRequest;
import com.example.kanban.application.dto.UpdateCardRequest;
import com.example.kanban.application.dto.UpdateColumnRequest;
import com.example.kanban.config.KanbanProperties;
import com.example.kanban.domain.Board;
import com.example.kanban.domain.Card;
import com.example.kanban.domain.CardId;
import com.example.kanban.domain.CardSource;
import com.example.kanban.domain.Column;
import com.example.kanban.domain.ColumnId;
import com.example.kanban.domain.Label;
import com.example.kanban.domain.Priority;
import com.example.kanban.domain.exception.DomainException;
import com.example.kanban.domain.exception.NotFoundException;
import com.example.kanban.domain.exception.ValidationException;
import com.example.kanban.domain.exception.WipLimitException;
import com.example.kanban.persistence.BoardMapper;
import com.example.kanban.persistence.KanbanRepository;
import com.example.kanban.persistence.PersistenceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * ボード操作のアプリケーションサービス（詳細設計 3. / 7.）。
 *
 * <p>トランザクション境界・ロック・版数管理をここで行う。
 * <ul>
 *   <li>読み取り: readLock 内で不可変スナップショット（{@link BoardDto}）まで作り、ロック外でシリアライズ</li>
 *   <li>更新: writeLock 内でディープコピーに変更を適用 → write-through 保存 → 成功時のみ原本と差し替え</li>
 * </ul>
 */
@Service
public class KanbanService implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(KanbanService.class);

    private final KanbanRepository repository;
    private final BoardMapper mapper;
    private final KanbanProperties properties;
    private final Clock clock;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);

    /** {@link #lock} で保護される可変状態。 */
    private Board board;

    public KanbanService(KanbanRepository repository, BoardMapper mapper, KanbanProperties properties, Clock clock) {
        this.repository = repository;
        this.mapper = mapper;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Bean 初期化の段階でロードを完了させる。HTTP サーバがリクエストを受け始める前に実行されるため、
     * 起動直後のリクエストが未初期化のボードを参照することはない。
     *
     * <p>データファイルの読み取りに失敗した場合は例外を伝播させ、起動そのものを失敗させる（fail-fast）。
     */
    @Override
    public void afterPropertiesSet() {
        loadOnStartup();
    }

    /** 起動時に 1 回ロードし、データがなければ既定列でボードを生成して保存する（F1 / 6.2-1）。 */
    public void loadOnStartup() {
        lock.writeLock().lock();
        try {
            Board loaded = withRepository(() -> repository.load());
            if (loaded.columns().isEmpty()) {
                Board seeded = Board.create(
                                loaded.id(), properties.boardName(), properties.defaultColumns(), clock.instant())
                        .withClock(clock);
                withRepository(() -> {
                    repository.save(seeded);
                    return null;
                });
                log.info("seeded new board '{}' with columns {}",
                        seeded.name(), seeded.columns().stream().map(Column::title).toList());
                this.board = seeded;
            } else {
                this.board = loaded.withClock(clock);
            }
            log.info("board ready: name={} version={} cards={} persistence={} storage={}",
                    board.name(), board.version(), board.cardCount(),
                    properties.persistence(), storageLocation());
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** 起動ログに出す保存場所（JSON はパス、リレーショナルは設定名）。 */
    private String storageLocation() {
        return properties.persistence().relational()
                ? "relational(spring.datasource.url)"
                : properties.dataFile().toAbsolutePath().toString();
    }

    // ------------------------------------------------------------- 読み取り

    /** ボードスナップショット。{@code q} / {@code label} / {@code priority} で絞り込み、{@code limit} で件数を切る（F7）。 */
    public BoardDto boardSnapshot(String q, Collection<String> labels, Collection<String> priorities, Integer limit) {
        lock.readLock().lock();
        try {
            Set<Label> labelFilter = toLabels(labels);
            Set<Priority> priorityFilter = toPriorities(priorities);
            boolean filtering = (q != null && !q.isBlank()) || !labelFilter.isEmpty() || !priorityFilter.isEmpty();
            if (!filtering) {
                return mapper.toDto(board, card -> true, limit);
            }
            return mapper.toDto(board, card -> card.matches(q, labelFilter, priorityFilter), limit);
        } finally {
            lock.readLock().unlock();
        }
    }

    /** 単一カード取得（GET /api/cards/{id}）。 */
    public CardDto card(CardId cardId) {
        lock.readLock().lock();
        try {
            return mapper.toDto(board.requireCard(cardId));
        } finally {
            lock.readLock().unlock();
        }
    }

    /** ラベル一覧（使用件数付き、GET /api/labels）。 */
    public List<LabelUsageDto> labelUsage() {
        lock.readLock().lock();
        try {
            List<Card> allCards = board.columns().stream().flatMap(column -> column.cards().stream()).toList();
            List<LabelUsageDto> result = new ArrayList<>();
            for (Label label : board.distinctLabels()) {
                long count = allCards.stream().filter(card -> card.labels().contains(label)).count();
                result.add(new LabelUsageDto(label.name(), count));
            }
            return List.copyOf(result);
        } finally {
            lock.readLock().unlock();
        }
    }
    // --------------------------------------------------------- 更新（カード）

    /** カード作成（F2）。{@code columnId} 省略時は最初の列、{@code index} 省略時は列末尾。 */
    public CardDto createCard(CreateCardRequest request) {
        return mutate(board -> {
            board.assertVersion(expected(request.expectedVersion()));
            ColumnId columnId = request.columnId() == null
                    ? firstColumnId(board)
                    : new ColumnId(request.columnId());
            Card card = board.addCard(
                    columnId,
                    request.title(),
                    request.description(),
                    Priority.from(request.priority()),
                    request.labels() == null ? List.of() : request.labels(),
                    request.assignee(),
                    request.dueDate(),
                    request.index() == null ? Integer.MAX_VALUE : request.index());
            return mapper.toDto(card);
        });
    }

    /** カードの部分更新（F3）。未指定 = 変更しない、空値 / {@code clear} = クリア。 */
    public CardDto updateCard(CardId cardId, UpdateCardRequest request) {
        return mutate(board -> {
            board.assertVersion(expected(request.expectedVersion()));
            Card current = board.requireCard(cardId);
            Set<String> clear = request.clear() == null ? Set.of() : Set.copyOf(request.clear());

            String title = request.title() == null ? current.title() : request.title();
            String description = mergeText(request.description(), clear.contains("description"), current.description());
            Priority priority = mergePriority(request.priority(), clear.contains("priority"), current.priority());
            List<String> labels = mergeLabels(request.labels(), clear.contains("labels"), current.labelNames());
            String assignee = mergeText(request.assignee(), clear.contains("assignee"), current.assignee());
            LocalDate dueDate = clear.contains("dueDate")
                    ? null
                    : (request.dueDate() == null ? current.dueDate() : request.dueDate());

            return mapper.toDto(board.updateCard(
                    cardId,
                    title,
                    description,
                    priority,
                    labels,
                    assignee,
                    dueDate,
                    toSource(request.source()),
                    clear.contains("source")));
        });
    }

    /** カード削除（F3）。 */
    public void deleteCard(CardId cardId, Long expectedVersion) {
        mutate(board -> {
            board.assertVersion(expected(expectedVersion));
            board.removeCard(cardId);
            return null;
        });
    }

    /** 列間移動・列内並び替え（F4 / F6）。WIP 超過は {@code force = true} で回避できる。 */
    public BoardDto moveCard(CardId cardId, MoveRequest request) {
        return mutate(board -> {
            board.assertVersion(expected(request.expectedVersion()));
            board.moveCard(cardId, new ColumnId(request.columnId()), request.index(), request.forceOrDefault());
            return mapper.toDto(board);
        });
    }
    // ------------------------------------------------------------- 更新（列）

    /** 列の追加（F5）。{@code wipLimit} 省略は 0（無制限）、{@code index} 省略は末尾。 */
    public ColumnDto addColumn(CreateColumnRequest request) {
        return mutate(board -> {
            board.assertVersion(expected(request.expectedVersion()));
            Column column = board.addColumn(
                    request.title(),
                    request.wipLimit() == null ? 0 : request.wipLimit(),
                    request.index() == null ? Integer.MAX_VALUE : request.index());
            return mapper.toDto(column);
        });
    }

    /** 列の名称 / WIP 上限の部分更新（F5 / F6）。 */
    public ColumnDto updateColumn(ColumnId columnId, UpdateColumnRequest request) {
        return mutate(board -> {
            board.assertVersion(expected(request.expectedVersion()));
            board.requireColumn(columnId);
            if (request.title() != null) {
                board.renameColumn(columnId, request.title());
            }
            if (request.wipLimit() != null) {
                board.changeColumnWipLimit(columnId, request.wipLimit());
            }
            return mapper.toDto(board.requireColumn(columnId));
        });
    }

    /** 列の並び替え（F5）。 */
    public BoardDto moveColumn(ColumnId columnId, MoveColumnRequest request) {
        return mutate(board -> {
            board.assertVersion(expected(request.expectedVersion()));
            board.moveColumn(columnId, request.index());
            return mapper.toDto(board);
        });
    }

    /** 列の削除（F5）。非空なら {@code reassignTo} へ移管する。 */
    public void deleteColumn(ColumnId columnId, ColumnId reassignTo, Long expectedVersion) {
        mutate(board -> {
            board.assertVersion(expected(expectedVersion));
            board.removeColumn(columnId, reassignTo);
            return null;
        });
    }

    // ------------------------------------------------------- 外部システム取り込み

    /**
     * 外部システム（Redmine など）からカードを一括取り込みする（片方向インポート）。
     *
     * <p>1 回の呼び出しで 1 回の write-through 保存にまとめるため、{@code version} の進みは
     * 「実際に適用した変更数」になる（取り込み自体は幂等: 同一外部参照の再取り込みは更新 or スキップ）。
     * WIP 上限に当たった件は {@code WIP_SKIPPED} として計上するだけで、既存カードを追い出さない（F6）。
     */
    public ImportSummaryDto importExternal(List<ExternalImportCommand> commands,
                                           boolean createMissingColumns,
                                           boolean updateExisting,
                                           Long expectedVersion) {
        return mutate(board -> {
            board.assertVersion(expected(expectedVersion));
            List<ExternalImportCommand> effective = commands == null ? List.of() : commands;
            List<ImportSummaryDto.ImportItemDto> items = new ArrayList<>();
            List<String> columnsCreated = new ArrayList<>();
            int created = 0;
            int updated = 0;
            int skipped = 0;
            int wipSkipped = 0;
            int failed = 0;

            for (ExternalImportCommand command : effective) {
                String sourceId = command.source() == null ? "?" : command.source().display();
                try {
                    ColumnId columnId = resolveImportColumn(board, command, createMissingColumns, columnsCreated);
                    Board.CardImport result = board.importCard(
                            command.source(),
                            columnId,
                            command.title(),
                            command.description(),
                            command.priority(),
                            command.labels(),
                            command.assignee(),
                            command.dueDate(),
                            updateExisting);
                    String columnTitle = board.column(resultCardColumn(board, result))
                            .map(Column::title)
                            .orElse(command.columnTitle());
                    switch (result.outcome()) {
                        case CREATED -> {
                            created++;
                            items.add(new ImportSummaryDto.ImportItemDto(
                                    sourceId, "CREATED", result.cardId().value(), columnTitle, null));
                        }
                        case UPDATED -> {
                            updated++;
                            items.add(new ImportSummaryDto.ImportItemDto(
                                    sourceId, "UPDATED", result.cardId().value(), columnTitle, null));
                        }
                        default -> {
                            skipped++;
                            items.add(new ImportSummaryDto.ImportItemDto(
                                    sourceId, "SKIPPED", result.cardId().value(), columnTitle, "already imported"));
                        }
                    }
                } catch (WipLimitException ex) {
                    wipSkipped++;
                    items.add(new ImportSummaryDto.ImportItemDto(
                            sourceId, "WIP_SKIPPED", null, command.columnTitle(), ex.getMessage()));
                } catch (DomainException ex) {
                    failed++;
                    items.add(new ImportSummaryDto.ImportItemDto(
                            sourceId, "FAILED", null, command.columnTitle(), ex.getMessage()));
                }
            }
            return new ImportSummaryDto(
                    effective.size(), created, updated, skipped, wipSkipped, failed,
                    List.copyOf(columnsCreated), board.version(), List.copyOf(items));
        });
    }

    /** 外部参照に紐づくカード ID（取り込み済み表示用）。無ければ空。 */
    public Optional<CardId> cardIdForSource(CardSource source) {
        lock.readLock().lock();
        try {
            return board.cardBySource(source).map(Card::id);
        } finally {
            lock.readLock().unlock();
        }
    }

    /** 取り込み先列を決める（タイトル一致 → 無ければ既定列 or 自動作成）。 */
    private static ColumnId resolveImportColumn(Board board,
                                                ExternalImportCommand command,
                                                boolean createMissingColumns,
                                                List<String> columnsCreated) {
        String title = command.columnTitle();
        if (title == null || title.isBlank()) {
            return firstColumnId(board);
        }
        Optional<Column> existing = board.columnByTitle(title);
        if (existing.isPresent()) {
            return existing.get().id();
        }
        if (!createMissingColumns) {
            return firstColumnId(board);
        }
        Column column = board.addColumn(title, 0, Integer.MAX_VALUE);
        columnsCreated.add(column.title());
        return column.id();
    }

    /** 取り込まれたカードが所属する列（結果サマリーに載せるため）。 */
    private static ColumnId resultCardColumn(Board board, Board.CardImport result) {
        return board.columns().stream()
                .filter(column -> column.card(result.cardId()).isPresent())
                .map(Column::id)
                .findFirst()
                .orElse(null);
    }

    // ------------------------------------------------------------- 内部ヘルパー

    /**
     * writeLock を取り、ボードのディープコピーに変更を適用して write-through 保存する（7. / 6.2-2）。
     *
     * <p>保存が失敗した場合（{@link PersistenceException}）、コピーは破棄して原本を引き継ぐ。
     * これによりメモリ上の状態とストレージが食い違わない（版数のズレによる恒久的な 409 を防ぐ）。
     */
    private <T> T mutate(BoardOperation<T> operation) {
        lock.writeLock().lock();
        try {
            Board working = board.copy();
            T result = operation.apply(working);
            try {
                withRepository(() -> {
                    repository.save(working);
                    return null;
                });
            } catch (RuntimeException ex) {
                log.warn("save failed; rolled back the in-memory change (version {})", board.version(), ex);
                throw ex;
            }
            board = working;
            return result;
        } finally {
            lock.writeLock().unlock();
        }
    }

    private <T> T withRepository(RepositoryCall<T> call) {
        try {
            return call.call();
        } catch (IOException ex) {
            throw new PersistenceException("persistence failure: " + ex.getMessage(), ex);
        }
    }

    private static ColumnId firstColumnId(Board board) {
        List<Column> columns = board.columns();
        if (columns.isEmpty()) {
            throw new NotFoundException("board has no column");
        }
        return columns.get(0).id();
    }

    /** {@code expectedVersion} 未指定は「検証しない」意味（負値で表現する）。 */
    private static long expected(Long expectedVersion) {
        return expectedVersion == null ? -1L : expectedVersion;
    }

    /** リクエストの外部参照をドメイン値へ。{@code null} は「変更なし」。 */
    private static CardSource toSource(CardSourceDto dto) {
        if (dto == null) {
            return null;
        }
        if (dto.type() == null || dto.type().isBlank() || dto.id() == null || dto.id().isBlank()) {
            throw new ValidationException("source requires both type and id");
        }
        return new CardSource(dto.type(), dto.id(), dto.url());
    }

    private static String mergeText(String requested, boolean cleared, String current) {
        if (cleared) {
            return null;
        }
        return requested == null ? current : requested;
    }

    private static Priority mergePriority(String requested, boolean cleared, Priority current) {
        if (cleared) {
            return Priority.NONE;
        }
        return requested == null ? current : Priority.from(requested);
    }

    private static List<String> mergeLabels(Collection<String> requested, boolean cleared, List<String> current) {
        if (cleared) {
            return List.of();
        }
        return requested == null ? current : List.copyOf(requested);
    }

    /** クエリパラメータをラベル集合へ変換する（カンマ区切りも許容、不正値は 400）。 */
    private static Set<Label> toLabels(Collection<String> rawValues) {
        Set<Label> labels = new LinkedHashSet<>();
        for (String raw : splitByComma(rawValues)) {
            labels.add(Label.of(raw));
        }
        return Set.copyOf(labels);
    }

    private static Set<Priority> toPriorities(Collection<String> rawValues) {
        Set<Priority> priorities = new LinkedHashSet<>();
        for (String raw : splitByComma(rawValues)) {
            priorities.add(Priority.from(raw));
        }
        return Set.copyOf(priorities);
    }

    private static List<String> splitByComma(Collection<String> rawValues) {
        if (rawValues == null) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (String raw : rawValues) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            for (String part : Arrays.asList(raw.split(","))) {
                if (!part.isBlank()) {
                    values.add(part.trim());
                }
            }
        }
        return values;
    }

    /** 現在の版数（起動前は -1）。ヘルスチェック・テスト用。 */
    public long currentVersion() {
        lock.readLock().lock();
        try {
            return board == null ? -1L : board.version();
        } finally {
            lock.readLock().unlock();
        }
    }

    @FunctionalInterface
    private interface BoardOperation<T> {
        T apply(Board board);
    }

    @FunctionalInterface
    private interface RepositoryCall<T> {
        T call() throws IOException;
    }
}
