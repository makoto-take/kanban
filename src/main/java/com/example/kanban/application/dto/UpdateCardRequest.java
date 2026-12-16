package com.example.kanban.application.dto;

import com.example.kanban.domain.Card;
import com.example.kanban.domain.Label;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/**
 * カードの部分更新（F3 / PATCH /api/cards/{id}）。
 *
 * <p>PATCH セマンティクス:
 * <ul>
 *   <li>フィールド未指定（{@code null}）= 変更しない</li>
 *   <li>空文字 / 空配列 = そのフィールドをクリアする</li>
 *   <li>{@code clear} にフィールド名を渡すと明示的にクリアできる（{@code dueDate} 等のクリア用）</li>
 * </ul>
 */
public record UpdateCardRequest(
        @Size(min = 1, max = Card.TITLE_MAX_LENGTH) String title,
        @Size(max = Card.DESCRIPTION_MAX_LENGTH) String description,
        String priority,
        @Size(max = Label.MAX_PER_CARD)
        List<@NotBlank @Size(max = Label.MAX_NAME_LENGTH) String> labels,
        @Size(max = Card.ASSIGNEE_MAX_LENGTH) String assignee,
        @PastOrPresent LocalDate dueDate,
        CardSourceDto source,
        List<@Pattern(regexp = "description|labels|priority|assignee|dueDate|source") String> clear,
        Long expectedVersion) {
}

