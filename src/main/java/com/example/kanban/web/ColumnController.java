package com.example.kanban.web;

import com.example.kanban.application.KanbanService;
import com.example.kanban.application.dto.BoardDto;
import com.example.kanban.application.dto.ColumnDto;
import com.example.kanban.application.dto.CreateColumnRequest;
import com.example.kanban.application.dto.MoveColumnRequest;
import com.example.kanban.application.dto.UpdateColumnRequest;
import com.example.kanban.domain.ColumnId;
import com.example.kanban.domain.exception.NotFoundException;
import com.example.kanban.domain.exception.ValidationException;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/** 列 API（詳細設計 5.1 / F5・F6）。 */
@RestController
@RequestMapping("/api/columns")
public class ColumnController {

    private final KanbanService service;

    public ColumnController(KanbanService service) {
        this.service = service;
    }

    /** 列作成。201 + {@code Location}。 */
    @PostMapping
    public ResponseEntity<ColumnDto> create(@Valid @RequestBody CreateColumnRequest request) {
        ColumnDto created = service.addColumn(request);
        return ResponseEntity.created(URI.create("/api/columns/" + created.id())).body(created);
    }

    /** 名称 / WIP 上限の部分更新。 */
    @PatchMapping("/{id}")
    public ColumnDto update(@PathVariable String id, @Valid @RequestBody UpdateColumnRequest request) {
        return service.updateColumn(PathIds.columnId(id), request);
    }

    /** 列の並び替え。 */
    @PostMapping("/{id}/move")
    public BoardDto move(@PathVariable String id, @Valid @RequestBody MoveColumnRequest request) {
        return service.moveColumn(PathIds.columnId(id), request);
    }

    /**
     * 列削除。204。
     *
     * <p>非空の列は {@code reassignTo} 必須。未指定なら 409 {@code COLUMN_NOT_EMPTY}、
     * 最終列の削除は 409 {@code LAST_COLUMN}（F5）。
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id,
                                       @RequestParam(name = "reassignTo", required = false) String reassignTo,
                                       @RequestParam(name = "expectedVersion", required = false) Long expectedVersion) {
        ColumnId reassignToId = parseReassignTo(reassignTo);
        service.deleteColumn(PathIds.columnId(id), reassignToId, expectedVersion);
        return ResponseEntity.noContent().build();
    }

    private static ColumnId parseReassignTo(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ColumnId.of(raw);
        } catch (ValidationException ex) {
            throw new NotFoundException("reassignTo column not found: " + raw);
        }
    }
}
