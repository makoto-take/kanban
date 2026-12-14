package com.example.kanban.persistence.jpa;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** ボード行リポジトリ（単一ボード前提のため行数は常に 1）。 */
public interface BoardRowRepository extends JpaRepository<BoardRow, UUID> {
}
