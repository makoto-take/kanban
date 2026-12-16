package com.example.kanban.web;

import com.example.kanban.application.KanbanService;
import com.example.kanban.application.dto.BoardDto;
import com.example.kanban.application.dto.CardDto;
import com.example.kanban.application.dto.ColumnDto;
import com.example.kanban.application.dto.CreateCardRequest;
import com.example.kanban.domain.Priority;
import com.example.kanban.domain.exception.NotFoundException;
import com.example.kanban.domain.exception.OptimisticConflictException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 詳細設計 9.: カード API のスライス検証（バリデーション 400 / 404 / 405 / ProblemDetail 形式）。 */
@WebMvcTest(CardController.class)
class CardControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    KanbanService service;

    private static final UUID CARD_ID = UUID.fromString("a7f30000-0000-0000-0000-000000000003");
    private static final UUID COLUMN_ID = UUID.fromString("c91a0000-0000-0000-0000-000000000002");

    private CardDto sampleCard() {
        return new CardDto(CARD_ID, "ログイン画面の実装", "フォーム検証を入れる", Priority.HIGH,
                List.of("ui"), "tanaka", LocalDate.parse("2026-12-20"),
                Instant.parse("2026-12-10T02:11:00Z"), Instant.parse("2026-12-13T09:20:04Z"), null);
    }

    @Test
    @DisplayName("F2: 作成は 201 + Location")
    void createReturnsCreated() throws Exception {
        when(service.createCard(any())).thenReturn(sampleCard());

        mockMvc.perform(post("/api/cards")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"ログイン画面の実装","priority":"HIGH","labels":["ui"],
                                 "assignee":"tanaka","dueDate":"2026-12-20"}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(CARD_ID.toString()))
                .andExpect(jsonPath("$.title").value("ログイン画面の実装"));
    }

    @Test
    @DisplayName("F2: ラベルは送信順のままサービスへ届く（Jackson の Set バインドで順が揺れない）")
    void createKeepsLabelOrder() throws Exception {
        when(service.createCard(any())).thenReturn(sampleCard());

        mockMvc.perform(post("/api/cards")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"A\",\"labels\":[\"db\",\"h2\",\"zeta\",\"alpha\"]}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateCardRequest> captor = ArgumentCaptor.forClass(CreateCardRequest.class);
        verify(service).createCard(captor.capture());
        assertThat(captor.getValue().labels()).containsExactly("db", "h2", "zeta", "alpha");
    }

    @Test
    @DisplayName("4.3: 空タイトルは 400 VALIDATION + fieldErrors")
    void blankTitleFailsValidation() throws Exception {
        mockMvc.perform(post("/api/cards")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.code").value(RestErrorCodes.VALIDATION))
                .andExpect(jsonPath("$.properties.fieldErrors[0].field").value("title"));
    }

    @Test
    @DisplayName("4.3: 200 文字超のタイトルは 400 VALIDATION")
    void tooLongTitleFailsValidation() throws Exception {
        mockMvc.perform(post("/api/cards")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + "x".repeat(201) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.VALIDATION))
                .andExpect(jsonPath("$.properties.fieldErrors[0].field").value("title"));
    }

    @Test
    @DisplayName("5.3: 不正 JSON は 400 VALIDATION")
    void malformedJson() throws Exception {
        mockMvc.perform(post("/api/cards")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.VALIDATION));
    }
    @Test
    @DisplayName("F3: PATCH の expectedVersion 不一致は 409 VERSION_CONFLICT")
    void patchConflict() throws Exception {
        when(service.updateCard(any(), any())).thenThrow(new OptimisticConflictException(3L, 5L));

        mockMvc.perform(patch("/api/cards/" + CARD_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"A2\",\"expectedVersion\":3}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.VERSION_CONFLICT))
                .andExpect(jsonPath("$.properties.expectedVersion").value(3))
                .andExpect(jsonPath("$.properties.currentVersion").value(5));
    }

    @Test
    @DisplayName("5.1: 削除は 204")
    void deleteReturnsNoContent() throws Exception {
        mockMvc.perform(delete("/api/cards/" + CARD_ID))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("5.3: 存在しない ID は 404 NOT_FOUND（instance 付き）")
    void unknownCardIsNotFound() throws Exception {
        when(service.card(any())).thenThrow(new NotFoundException("card not found"));

        mockMvc.perform(get("/api/cards/" + CARD_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.NOT_FOUND))
                .andExpect(jsonPath("$.instance").value("/api/cards/" + CARD_ID));
    }

    @Test
    @DisplayName("5.3: UUID 不正のパス変数は 404 NOT_FOUND（他タブで削除済みと同じ扱い）")
    void malformedIdIsNotFound() throws Exception {
        mockMvc.perform(get("/api/cards/not-a-uuid"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.NOT_FOUND));
    }

    @Test
    @DisplayName("5.3: 未対応メソッドは 405 METHOD_NOT_ALLOWED")
    void putIsNotAllowed() throws Exception {
        mockMvc.perform(put("/api/cards/" + CARD_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"A2\"}"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists("Allow"))
                .andExpect(jsonPath("$.code").value(RestErrorCodes.METHOD_NOT_ALLOWED));
    }

    @Test
    @DisplayName("4.3: move の columnId / index 欠落は 400 VALIDATION")
    void moveRequiresColumnAndIndex() throws Exception {
        mockMvc.perform(post("/api/cards/" + CARD_ID + "/move")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.VALIDATION))
                .andExpect(jsonPath("$.properties.fieldErrors[0].field").exists());
    }

    @Test
    @DisplayName("F4: move は更新後のスナップショットを返す")
    void moveReturnsBoard() throws Exception {
        ColumnDto column = new ColumnDto(COLUMN_ID, "進行中", 3, List.of(sampleCard()));
        BoardDto board = new BoardDto(UUID.randomUUID(), "My Board", 18L,
                Instant.parse("2026-12-13T09:24:11.512Z"), List.of(column));
        when(service.moveCard(any(), any())).thenReturn(board);

        mockMvc.perform(post("/api/cards/" + CARD_ID + "/move")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"columnId\":\"" + COLUMN_ID + "\",\"index\":0,\"force\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(18))
                .andExpect(jsonPath("$.columns[0].title").value("進行中"));
    }
}

