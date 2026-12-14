package com.example.kanban.web;

import com.example.kanban.application.KanbanService;
import com.example.kanban.application.dto.BoardDto;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** ボードスナップショット（詳細設計 5.1: {@code GET /api/board}）。 */
@RestController
@RequestMapping("/api/board")
public class BoardController {

    private final KanbanService service;

    public BoardController(KanbanService service) {
        this.service = service;
    }

    /**
     * 絞り込み可能なボードスナップショット。
     *
     * @param q         タイトル・説明の部分一致（F7）
     * @param label     ラベル（繰り返し指定・カンマ区切り可）
     * @param priority  優先度（NONE / LOW / MEDIUM / HIGH / URGENT）
     * @param limit     返すカード総数の上限
     */
    @GetMapping
    public BoardDto board(@RequestParam(name = "q", required = false) String q,
                          @RequestParam(name = "label", required = false) List<String> labels,
                          @RequestParam(name = "priority", required = false) List<String> priorities,
                          @RequestParam(name = "limit", required = false) Integer limit) {
        return service.boardSnapshot(q, labels, priorities, limit);
    }
}
