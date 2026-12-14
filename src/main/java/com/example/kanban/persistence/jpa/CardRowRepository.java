package com.example.kanban.persistence.jpa;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** カード行リポジトリ。列内の順序（{@code sort_order}）を保ったまま一括取得する。 */
public interface CardRowRepository extends JpaRepository<CardRow, UUID> {

    @Query("""
            select c from CardRow c
            where c.columnId in :columnIds
            order by c.columnId, c.sortOrder
            """)
    List<CardRow> findAllForColumns(@Param("columnIds") Collection<UUID> columnIds);
}
