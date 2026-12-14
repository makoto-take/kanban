package com.example.kanban.web;

import com.example.kanban.application.KanbanService;
import com.example.kanban.application.dto.BoardDto;
import com.example.kanban.application.dto.CardDto;
import com.example.kanban.application.dto.CreateCardRequest;
import com.example.kanban.application.dto.MoveRequest;
import com.example.kanban.application.dto.UpdateCardRequest;
import com.example.kanban.domain.CardId;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/** カード API（詳細設計 5.1）。 */
@RestController
@RequestMapping("/api/cards")
public class CardController {

    private final KanbanService service;

    public CardController(KanbanService service) {
        this.service = service;
    }

    /** カード作成（F2）。201 + {@code Location}。 */
    @PostMapping
    public ResponseEntity<CardDto> create(@Valid @RequestBody CreateCardRequest request) {
        CardDto created = service.createCard(request);
        return ResponseEntity.created(URI.create("/api/cards/" + created.id())).body(created);
    }

    /** カード取得。 */
    @GetMapping("/{id}")
    public CardDto get(@PathVariable String id) {
        return service.card(PathIds.cardId(id));
    }

    /** 部分更新（F3）。{@code expectedVersion} 不一致は 409 {@code VERSION_CONFLICT}（F9）。 */
    @PatchMapping("/{id}")
    public CardDto update(@PathVariable String id, @Valid @RequestBody UpdateCardRequest request) {
        return service.updateCard(PathIds.cardId(id), request);
    }

    /** 削除。204。 */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id,
                                       @RequestParam(name = "expectedVersion", required = false) Long expectedVersion) {
        service.deleteCard(PathIds.cardId(id), expectedVersion);
        return ResponseEntity.noContent().build();
    }

    /** 列間移動・列内並び替え（F4 / F6）。 */
    @PostMapping("/{id}/move")
    public BoardDto move(@PathVariable String id, @Valid @RequestBody MoveRequest request) {
        CardId cardId = PathIds.cardId(id);
        return service.moveCard(cardId, request);
    }
}
