package com.example.kanban.persistence.jpa;

import com.example.kanban.config.KanbanProperties;
import com.example.kanban.domain.Board;
import com.example.kanban.domain.Card;
import com.example.kanban.domain.CardId;
import com.example.kanban.domain.CardSource;
import com.example.kanban.domain.Column;
import com.example.kanban.domain.ColumnId;
import com.example.kanban.domain.Priority;
import com.example.kanban.domain.exception.ValidationException;
import com.example.kanban.persistence.JsonFileKanbanRepository;
import com.example.kanban.persistence.KanbanRepository;
import com.example.kanban.persistence.PersistenceException;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * H2 + Spring Data JPA によるリポジトリ（設計 11 の拡張点 = v2 相当）。
 *
 * <p>{@code kanban.persistence=h2} で有効化される（既定は JSON 実装）。Web 層・サービス層・domain は
 * 一切変更不要で、{@link KanbanRepository} の差し替えだけで RDB 化する（設計 3. / NF5）。
 *
 * <p>書き込みは差分同期: 既存行を {@code id} で付き合わせ、変更のあった行だけを UPDATE し、
 * 不要になった行を DELETE する。列・カードの順序は {@code sort_order} 列（設計 4.2 の添字モデルの RDB 版）。
 * 呼び出し側（{@code KanbanService}）が writeLock で直列化するため、トランザクションは 1 書き込み = 1 件で十分。
 */
@Repository
@Primary
@ConditionalOnProperty(name = "kanban.persistence", havingValue = "h2")
public class JpaKanbanRepository implements KanbanRepository {

    private static final Logger log = LoggerFactory.getLogger(JpaKanbanRepository.class);

    private final BoardRowRepository boardRows;
    private final ColumnRowRepository columnRows;
    private final CardRowRepository cardRows;
    private final EntityManager entityManager;
    private final JsonFileKanbanRepository jsonRepository;
    private final KanbanProperties properties;

    public JpaKanbanRepository(BoardRowRepository boardRows,
                               ColumnRowRepository columnRows,
                               CardRowRepository cardRows,
                               EntityManager entityManager,
                               JsonFileKanbanRepository jsonRepository,
                               KanbanProperties properties) {
        this.boardRows = boardRows;
        this.columnRows = columnRows;
        this.cardRows = cardRows;
        this.entityManager = entityManager;
        this.jsonRepository = jsonRepository;
        this.properties = properties;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Board load() throws IOException {
        BoardRow stored = firstBoardRow();
        if (stored != null) {
            return toDomain(stored);
        }
        if (properties.importFromJson()) {
            Board legacy = jsonRepository.load();
            if (legacy.version() > 0L || !legacy.columns().isEmpty()) {
                sync(legacy);
                log.info("imported legacy {} ({} columns, {} cards) into H2",
                        properties.dataFile().toAbsolutePath(),
                        legacy.columns().size(),
                        legacy.cardCount());
                return legacy;
            }
        }
        log.info("no board row in H2; starting with an empty board");
        return Board.empty(properties.boardName(), Instant.now());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void save(Board board) {
        try {
            sync(board);
        } catch (DataAccessException ex) {
            throw new PersistenceException("h2 persistence failure: " + ex.getMessage(), ex);
        }
    }

    // ------------------------------------------------------------------- 読み取り

    private BoardRow firstBoardRow() {
        List<BoardRow> all = boardRows.findAll();
        if (all.isEmpty()) {
            return null;
        }
        if (all.size() > 1) {
            log.warn("expected a single board row but found {}; using the oldest id", all.size());
        }
        return all.stream().sorted((a, b) -> a.getId().compareTo(b.getId())).findFirst().orElseThrow();
    }

    private Board toDomain(BoardRow row) {
        List<ColumnRow> columnRowsForBoard = columnRows.findByBoardIdOrderBySortOrderAsc(row.getId());
        List<UUID> columnIds = columnRowsForBoard.stream().map(ColumnRow::getId).toList();

        Map<UUID, List<Card>> cardsByColumn = new LinkedHashMap<>();
        if (!columnIds.isEmpty()) {
            for (CardRow cardRow : cardRows.findAllForColumns(columnIds)) {
                cardsByColumn
                        .computeIfAbsent(cardRow.getColumnId(), key -> new ArrayList<>())
                        .add(toCard(cardRow));
            }
        }

        List<Column> columns = new ArrayList<>();
        for (ColumnRow columnRow : columnRowsForBoard) {
            columns.add(Column.restore(
                    new ColumnId(columnRow.getId()),
                    columnRow.getTitle(),
                    columnRow.getWipLimit(),
                    cardsByColumn.getOrDefault(columnRow.getId(), List.of())));
        }
        return Board.restore(row.getId(), row.getName(), row.getVersion(), row.getUpdatedAt(), columns);
    }

    private Card toCard(CardRow row) {
        return Card.restore(
                new CardId(row.getId()),
                row.getTitle(),
                row.getDescription(),
                row.getPriority() == null ? Priority.NONE : row.getPriority(),
                List.copyOf(row.getLabels()),
                row.getAssignee(),
                row.getDueDate(),
                row.getCreatedAt(),
                row.getUpdatedAt(),
                toSource(row));
    }

    /** {@code (source_type, source_id)} が揃っている場合だけ外部参照として復元する。 */
    private static CardSource toSource(CardRow row) {
        if (row.getSourceType() == null || row.getSourceId() == null) {
            return null;
        }
        try {
            return new CardSource(row.getSourceType(), row.getSourceId(), row.getSourceUrl());
        } catch (ValidationException ex) {
            throw new PersistenceException("invalid persisted card source row " + row.getId() + ": " + ex.getMessage(), ex);
        }
    }
    // ------------------------------------------------------------------- 書き込み

    /**
     * 集計を行へ差分同期する。
     *
     * <p>既存行は {@code id} で付き合わせ、変更分だけ UPDATE、消えた行は DELETE する
     * （集計まるごと DELETE+INSERT にしない理由: 行単位の利点を保ち、転送・書き込み量を減らすため）。
     */
    private void sync(Board board) {
        UUID boardId = board.id();

        BoardRow boardRow = boardRows.findById(boardId).orElse(null);
        if (boardRow == null) {
            boardRow = new BoardRow(boardId, board.name(), board.version(), board.updatedAt());
        } else {
            boardRow.setName(board.name());
            boardRow.setVersion(board.version());
            boardRow.setUpdatedAt(board.updatedAt());
        }
        boardRows.save(boardRow);

        List<ColumnRow> storedColumns = columnRows.findByBoardIdOrderBySortOrderAsc(boardId);
        Map<UUID, CardRow> storedCards = new LinkedHashMap<>();
        if (!storedColumns.isEmpty()) {
            List<UUID> storedColumnIds = storedColumns.stream().map(ColumnRow::getId).toList();
            for (CardRow cardRow : cardRows.findAllForColumns(storedColumnIds)) {
                storedCards.put(cardRow.getId(), cardRow);
            }
        }

        syncColumns(board, boardId, storedColumns);
        syncCards(board, storedCards);
        deleteStale(storedColumns, storedCards, board);
        entityManager.flush();
    }

    private void syncColumns(Board board, UUID boardId, List<ColumnRow> storedColumns) {
        List<ColumnRow> toWrite = new ArrayList<>();
        int index = 0;
        for (Column column : board.columns()) {
            UUID columnId = column.id().value();
            ColumnRow row = findStored(storedColumns, columnId);
            if (row == null) {
                row = new ColumnRow(columnId, boardId, column.title(), column.wipLimit(), index);
            } else {
                row.setBoardId(boardId);
                row.setTitle(column.title());
                row.setWipLimit(column.wipLimit());
                row.setSortOrder(index);
            }
            toWrite.add(row);
            index++;
        }
        columnRows.saveAll(toWrite);
    }

    private void syncCards(Board board, Map<UUID, CardRow> storedCards) {
        List<CardRow> toWrite = new ArrayList<>();
        for (Column column : board.columns()) {
            UUID columnId = column.id().value();
            int index = 0;
            for (Card card : column.cards()) {
                UUID cardId = card.id().value();
                CardRow row = storedCards.get(cardId);
                if (row == null) {
                    row = new CardRow(cardId, columnId, card.title(), card.priority(),
                            card.createdAt(), card.updatedAt());
                }
                row.setColumnId(columnId);
                row.setTitle(card.title());
                row.setDescription(card.description());
                row.setPriority(card.priority() == null ? Priority.NONE : card.priority());
                row.setAssignee(card.assignee());
                row.setDueDate(card.dueDate());
                row.setUpdatedAt(card.updatedAt());
                row.setSortOrder(index);
                CardSource source = card.source();
                row.setSourceType(source == null ? null : source.type());
                row.setSourceId(source == null ? null : source.id());
                row.setSourceUrl(source == null ? null : source.url());
                row.getLabels().clear();
                row.getLabels().addAll(card.labelNames());
                toWrite.add(row);
                index++;
            }
        }
        cardRows.saveAll(toWrite);
    }

    /**
     * 差分の後片付け: ドメインスナップショットに残らなかった行だけを DELETE する。
     *
     * <p>削除は必ず upsert の後に行う。列削除 + {@code reassignTo} で移管されたカードは
     * 「削除対象の列に属していた」だけなので、列 ID 単位で消すとまだ生きている行を
     * Hibernate から merge しようとして {@code ObjectDeletedException} になる。
     * ID 集合で差分を取ることでそれを避ける。
     */
    private void deleteStale(List<ColumnRow> storedColumns,
                             Map<UUID, CardRow> storedCards,
                             Board board) {
        Set<UUID> liveColumnIds = board.columns().stream().map(column -> column.id().value())
                .collect(Collectors.toSet());
        Set<UUID> liveCardIds = board.columns().stream()
                .flatMap(column -> column.cards().stream())
                .map(card -> card.id().value())
                .collect(Collectors.toSet());

        List<UUID> staleCardIds = storedCards.keySet().stream()
                .filter(id -> !liveCardIds.contains(id))
                .toList();
        List<UUID> staleColumnIds = storedColumns.stream()
                .map(ColumnRow::getId)
                .filter(id -> !liveColumnIds.contains(id))
                .toList();

        // カード行を先に消すとラベル行（@ElementCollection）も同時に除去される。
        if (!staleCardIds.isEmpty()) {
            cardRows.deleteAllById(staleCardIds);
            log.debug("removed {} stale card row(s)", staleCardIds.size());
        }
        if (!staleColumnIds.isEmpty()) {
            columnRows.deleteAllById(staleColumnIds);
            log.debug("removed {} stale column row(s)", staleColumnIds.size());
        }
    }

    private static ColumnRow findStored(List<ColumnRow> storedColumns, UUID columnId) {
        for (ColumnRow stored : storedColumns) {
            if (stored.getId().equals(columnId)) {
                return stored;
            }
        }
        return null;
    }
}



