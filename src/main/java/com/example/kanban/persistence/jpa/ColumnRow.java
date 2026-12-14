package com.example.kanban.persistence.jpa;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.util.UUID;

/**
 * {@code column} 行。列の並び順は {@code sort_order} 列で持つ（設計 4.2 の添字モデルの RDB 版）。
 *
 * <p>あえて {@code @ManyToOne} は使わず、{@code board_id} を素の列として持つ。
 * 集計まるごと読み書きする現行モデルに合わせ、永続化単位を明示するため。
 */
@Entity
@Table(name = "kanban_column",
        indexes = @Index(name = "ix_kanban_column_board", columnList = "board_id, sort_order"))
public class ColumnRow {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "board_id", nullable = false)
    private UUID boardId;

    @Column(name = "title", nullable = false, length = 100)
    private String title;

    @Column(name = "wip_limit", nullable = false)
    private int wipLimit;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected ColumnRow() {
    }

    public ColumnRow(UUID id, UUID boardId, String title, int wipLimit, int sortOrder) {
        this.id = id;
        this.boardId = boardId;
        this.title = title;
        this.wipLimit = wipLimit;
        this.sortOrder = sortOrder;
    }

    public UUID getId() {
        return id;
    }

    public UUID getBoardId() {
        return boardId;
    }

    public void setBoardId(UUID boardId) {
        this.boardId = boardId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public int getWipLimit() {
        return wipLimit;
    }

    public void setWipLimit(int wipLimit) {
        this.wipLimit = wipLimit;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }
}
