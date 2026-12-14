package com.example.kanban.persistence;

import com.example.kanban.domain.Board;

import java.io.IOException;

/**
 * ボード永続化のインターフェース（詳細設計 6.1 / NF5）。
 *
 * <p>RDB 実装へ差し替えても Web 層・サービス層は変更しない。
 */
public interface KanbanRepository {

    /** 永続化ファイルを読み込む。存在しない場合は列を持たない空のボードを返す。 */
    Board load() throws IOException;

    /** 集計全体を書き込む（write-through、6.2）。 */
    void save(Board board) throws IOException;
}
