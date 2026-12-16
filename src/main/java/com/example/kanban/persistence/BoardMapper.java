package com.example.kanban.persistence;

import com.example.kanban.application.dto.BoardDto;
import com.example.kanban.application.dto.CardDto;
import com.example.kanban.application.dto.CardSourceDto;
import com.example.kanban.application.dto.ColumnDto;
import com.example.kanban.domain.Board;
import com.example.kanban.domain.Card;
import com.example.kanban.domain.CardId;
import com.example.kanban.domain.CardSource;
import com.example.kanban.domain.Column;
import com.example.kanban.domain.ColumnId;
import com.example.kanban.domain.Priority;
import com.example.kanban.domain.exception.ValidationException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * domain &lt;-&gt; DTO 変換（詳細設計 6.3）。
 *
 * <p>domain 側には Jackson アノテーションを付けない。JSON として入出力されるのは DTO のみ。
 */
@Component
public class BoardMapper {

    public BoardDto toDto(Board board) {
        return toDto(board, card -> true, null);
    }

    /**
     * 絞り込み済みスナップショットを作る。列は保持し、{@code filter} に合致したカードだけを入れる（8.）。
     *
     * @param limit 返すカード総数の上限（{@code null} / 0 以下は無制限）
     */
    public BoardDto toDto(Board board, Predicate<Card> filter, Integer limit) {
        int remaining = limit == null || limit <= 0 ? Integer.MAX_VALUE : limit;
        List<ColumnDto> columnDtos = new ArrayList<>();
        for (Column column : board.columns()) {
            List<CardDto> cardDtos = new ArrayList<>();
            for (Card card : column.cards()) {
                if (remaining <= 0) {
                    break;
                }
                if (filter.test(card)) {
                    cardDtos.add(toDto(card));
                    remaining--;
                }
            }
            columnDtos.add(new ColumnDto(column.id().value(), column.title(), column.wipLimit(), cardDtos));
        }
        return new BoardDto(board.id(), board.name(), board.version(), board.updatedAt(), columnDtos);
    }

    public ColumnDto toDto(Column column) {
        return new ColumnDto(
                column.id().value(),
                column.title(),
                column.wipLimit(),
                column.cards().stream().map(this::toDto).toList());
    }

    public CardDto toDto(Card card) {
        return new CardDto(
                card.id().value(),
                card.title(),
                card.description(),
                card.priority(),
                card.labelNames(),
                card.assignee(),
                card.dueDate(),
                card.createdAt(),
                card.updatedAt(),
                toDto(card.source()));
    }

    private static CardSourceDto toDto(CardSource source) {
        return source == null ? null : new CardSourceDto(source.type(), source.id(), source.url());
    }

    private static CardSource toDomain(CardSourceDto dto) {
        if (dto == null || (dto.type() == null && dto.id() == null)) {
            return null;
        }
        try {
            return new CardSource(dto.type(), dto.id(), dto.url());
        } catch (ValidationException ex) {
            throw new PersistenceException("invalid persisted card source: " + ex.getMessage(), ex);
        }
    }

    /** DTO（＝ファイル内容）からドメインを再構築する。 */
    public Board toDomain(BoardDto dto) {
        List<Column> columns = new ArrayList<>();
        if (dto.columns() != null) {
            for (ColumnDto columnDto : dto.columns()) {
                columns.add(toColumnDomain(columnDto));
            }
        }
        return Board.restore(dto.id(), dto.name(), dto.version(), dto.updatedAt(), columns);
    }

    private Column toColumnDomain(ColumnDto dto) {
        List<Card> cards = new ArrayList<>();
        if (dto.cards() != null) {
            for (CardDto cardDto : dto.cards()) {
                cards.add(toCardDomain(cardDto));
            }
        }
        return Column.restore(new ColumnId(requireId(dto.id(), "column")), dto.title(), dto.wipLimit(), cards);
    }

    private Card toCardDomain(CardDto dto) {
        return Card.restore(
                new CardId(requireId(dto.id(), "card")),
                dto.title(),
                dto.description(),
                dto.priority() == null ? Priority.NONE : dto.priority(),
                dto.labels(),
                dto.assignee(),
                dto.dueDate(),
                dto.createdAt(),
                dto.updatedAt(),
                toDomain(dto.source()));
    }

    private static UUID requireId(UUID id, String what) {
        if (id == null) {
            throw new PersistenceException("missing id in persisted " + what);
        }
        return id;
    }
}
