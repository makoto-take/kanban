package com.example.kanban.web;

import com.example.kanban.domain.CardId;
import com.example.kanban.domain.ColumnId;
import com.example.kanban.domain.exception.NotFoundException;
import com.example.kanban.domain.exception.ValidationException;

/**
 * パス変数 ID の解析ヘルパー。
 *
 * <p>書式不正の ID は「存在しない」ものとして {@link NotFoundException}（404 {@code NOT_FOUND}）へ揃える。
 * SPA は URL に最新のボード値を使うため、書式不正 ＝ 他タブで既に削除済み、と同じ扱いになる。
 */
final class PathIds {

    private PathIds() {
    }

    static CardId cardId(String raw) {
        try {
            return CardId.of(raw);
        } catch (ValidationException ex) {
            throw new NotFoundException("card not found: " + raw);
        }
    }

    static ColumnId columnId(String raw) {
        try {
            return ColumnId.of(raw);
        } catch (ValidationException ex) {
            throw new NotFoundException("column not found: " + raw);
        }
    }
}
