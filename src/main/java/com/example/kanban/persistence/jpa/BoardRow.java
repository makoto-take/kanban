package com.example.kanban.persistence.jpa;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code board} 行（設計 11 の RDB 化: 単一ボード前提で 1 行）。
 *
 * <p>{@code version} は F9 のオプティミスティック制御に使う値そのもの。
 * JPA の {@code @Version} は使わない（競合検知は集計側 {@code Board#assertVersion} が担う）。
 */
@Entity
@Table(name = "kanban_board")
public class BoardRow {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "updated_at", nullable = false, columnDefinition = "timestamp(9)")
    private Instant updatedAt;

    protected BoardRow() {
    }

    public BoardRow(UUID id, String name, long version, Instant updatedAt) {
        this.id = id;
        this.name = name;
        this.version = version;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public long getVersion() {
        return version;
    }

    public void setVersion(long version) {
        this.version = version;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
