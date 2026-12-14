package com.example.kanban.web;

import com.example.kanban.application.KanbanService;
import com.example.kanban.application.dto.LabelUsageDto;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** ラベル一覧 API（詳細設計 5.1: {@code GET /api/labels}、使用件数付き）。 */
@RestController
public class LabelController {

    private final KanbanService service;

    public LabelController(KanbanService service) {
        this.service = service;
    }

    @GetMapping("/api/labels")
    public List<LabelUsageDto> labels() {
        return service.labelUsage();
    }
}
