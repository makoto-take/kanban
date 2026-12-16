package com.example.kanban.persistence.jpa;

import com.example.kanban.domain.Priority;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * {@code card} 行。列内顺序は {@code sort_order}、ラベルは {@code kanban_card_label} の
 * 子テーブル（{@code @ElementCollection}）へ正規化する。
 *
 * <p>{@code priority} は {@code @Enumerated(STRING)} で domain の {@code Priority} をそのまま使う。
 * domain 側に JPA 注釈は付けない（設計 3. の層依存ルール）。
 */
@Entity
@Table(name = "kanban_card",
        indexes = @Index(name = "ix_kanban_card_column", columnList = "column_id, sort_order"))
public class CardRow {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "column_id", nullable = false)
    private UUID columnId;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "description", length = 4000)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false, length = 10)
    private Priority priority;

    @Column(name = "assignee", length = 100)
    private String assignee;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "created_at", nullable = false, columnDefinition = "timestamp(9)")
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false, columnDefinition = "timestamp(9)")
    private Instant updatedAt;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    /** 外部システム参照（Redmine 連携など）。{@code (sourceType, sourceId)} で一意。 */
    @Column(name = "source_type", length = 20)
    private String sourceType;

    @Column(name = "source_id", length = 100)
    private String sourceId;

    @Column(name = "source_url", length = 500)
    private String sourceUrl;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "kanban_card_label", joinColumns = @JoinColumn(name = "card_id"))
    @OrderColumn(name = "label_index")
    @Column(name = "label", nullable = false, length = 50)
    private List<String> labels = new ArrayList<>();

    protected CardRow() {
    }

    public CardRow(UUID id, UUID columnId, String title, Priority priority, Instant createdAt, Instant updatedAt) {
        this.id = id;
        this.columnId = columnId;
        this.title = title;
        this.priority = priority;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public UUID getColumnId() {
        return columnId;
    }

    public void setColumnId(UUID columnId) {
        this.columnId = columnId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Priority getPriority() {
        return priority;
    }

    public void setPriority(Priority priority) {
        this.priority = priority;
    }

    public String getAssignee() {
        return assignee;
    }

    public void setAssignee(String assignee) {
        this.assignee = assignee;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public void setDueDate(LocalDate dueDate) {
        this.dueDate = dueDate;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    public List<String> getLabels() {
        return labels;
    }

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public String getSourceId() {
        return sourceId;
    }

    public void setSourceId(String sourceId) {
        this.sourceId = sourceId;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public void setSourceUrl(String sourceUrl) {
        this.sourceUrl = sourceUrl;
    }
}
