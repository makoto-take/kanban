package com.example.kanban.persistence.jpa;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/** 列行リポジトリ。読み取りは並び順を保証する。 */
public interface ColumnRowRepository extends JpaRepository<ColumnRow, UUID> {

    List<ColumnRow> findByBoardIdOrderBySortOrderAsc(UUID boardId);
}
