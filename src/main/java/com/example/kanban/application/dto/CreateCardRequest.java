package com.example.kanban.application.dto;

import com.example.kanban.domain.Card;
import com.example.kanban.domain.Label;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * カード作成リクエスト（F2 / POST /api/cards）。
 *
 * <p>{@code priority} は文字列で受け、ドメイン側で {@code Priority} へ変換する
 * （不正値は 400 {@code VALIDATION} としてフィールド情報を返すため）。
 * {@code columnId} 省略時は最初の列、{@code index} 省略時は列末尾へ追加する。
 *
 * <p>{@code labels} をあえて {@code List} にしている点に注意: Jackson は {@code Set} を
 * ハッシュ系集合にバインドするため順序が失われ、レスポンス・保存 JSON のラベル順が揺れる
 * （ドメイン側 {@code Label.setOf} が挿入順を保ち重複を除くので、入力順はここで確保する）。
 */
public record CreateCardRequest(
        @NotBlank @Size(max = Card.TITLE_MAX_LENGTH) String title,
        @Size(max = Card.DESCRIPTION_MAX_LENGTH) String description,
        String priority,
        @Size(max = Label.MAX_PER_CARD)
        List<@NotBlank @Size(max = Label.MAX_NAME_LENGTH) String> labels,
        @Size(max = Card.ASSIGNEE_MAX_LENGTH) String assignee,
        LocalDate dueDate,
        UUID columnId,
        Integer index,
        Long expectedVersion) {
}
