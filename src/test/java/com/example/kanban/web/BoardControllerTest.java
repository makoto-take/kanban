package com.example.kanban.web;

import com.example.kanban.application.KanbanService;
import com.example.kanban.application.dto.BoardDto;
import com.example.kanban.application.dto.CardDto;
import com.example.kanban.application.dto.ColumnDto;
import com.example.kanban.domain.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 詳細設計 9.: {@code GET /api/board} のスライス検証（ProblemDetail 形式含む）。 */
@WebMvcTest(BoardController.class)
class BoardControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    KanbanService service;

    private static final UUID BOARD_ID = UUID.fromString("1f0c0000-0000-0000-0000-000000000001");
    private static final UUID COLUMN_ID = UUID.fromString("c91a0000-0000-0000-0000-000000000002");
    private static final UUID CARD_ID = UUID.fromString("a7f30000-0000-0000-0000-000000000003");

    private BoardDto sampleBoard() {
        CardDto card = new CardDto(CARD_ID, "ログイン画面の実装", "フォーム検証を入れる",
                com.example.kanban.domain.Priority.HIGH, List.of("ui", "auth"), "tanaka",
                java.time.LocalDate.parse("2026-12-20"),
                Instant.parse("2026-12-10T02:11:00Z"), Instant.parse("2026-12-13T09:20:04Z"), null);
        ColumnDto column = new ColumnDto(COLUMN_ID, "未着手", 5, List.of(card));
        return new BoardDto(BOARD_ID, "My Board", 17L, Instant.parse("2026-12-13T09:24:11.512Z"),
                List.of(column));
    }

    @Test
    @DisplayName("5.2: ボードスナップショットを設計通りの JSON で返す")
    void boardSnapshot() throws Exception {
        when(service.boardSnapshot(any(), any(), any(), any())).thenReturn(sampleBoard());

        mockMvc.perform(get("/api/board"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(BOARD_ID.toString()))
                .andExpect(jsonPath("$.name").value("My Board"))
                .andExpect(jsonPath("$.version").value(17))
                .andExpect(jsonPath("$.updatedAt").value("2026-12-13T09:24:11.512Z"))
                .andExpect(jsonPath("$.columns[0].title").value("未着手"))
                .andExpect(jsonPath("$.columns[0].wipLimit").value(5))
                .andExpect(jsonPath("$.columns[0].cards[0].title").value("ログイン画面の実装"))
                .andExpect(jsonPath("$.columns[0].cards[0].priority").value("HIGH"))
                .andExpect(jsonPath("$.columns[0].cards[0].labels").isArray())
                .andExpect(jsonPath("$.columns[0].cards[0].dueDate").value("2026-12-20"));
    }

    @Test
    @DisplayName("F7: q / label / priority / limit をサービスへ受け渡す")
    void passesFiltersThrough() throws Exception {
        when(service.boardSnapshot(any(), any(), any(), any())).thenReturn(sampleBoard());

        mockMvc.perform(get("/api/board")
                        .param("q", "ログイン")
                        .param("label", "ui,auth")
                        .param("priority", "HIGH")
                        .param("limit", "3"))
                .andExpect(status().isOk());

        verify(service).boardSnapshot(eq("ログイン"), eq(List.of("ui", "auth")), eq(List.of("HIGH")), eq(3));
    }

    @Test
    @DisplayName("5.3: 不正な priority は 400 VALIDATION（ProblemDetail + code）")
    void invalidPriorityIsProblemDetail() throws Exception {
        when(service.boardSnapshot(any(), any(), any(), any()))
                .thenThrow(new ValidationException("invalid priority: URGENRT"));

        mockMvc.perform(get("/api/board").param("priority", "URGENRT"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.VALIDATION))
                .andExpect(jsonPath("$.title").value("Validation failed"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("invalid priority: URGENRT"))
                .andExpect(jsonPath("$.instance").value("/api/board"));
    }

    @Test
    @DisplayName("F9 支援: 未解決の API パスは 404 NOT_FOUND の ProblemDetail")
    void unknownApiPathIsNotFound() throws Exception {
        mockMvc.perform(get("/api/nope"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.NOT_FOUND));
    }
}
