package com.example.kanban.web;

import com.example.kanban.application.KanbanService;
import com.example.kanban.application.dto.ColumnDto;
import com.example.kanban.domain.ColumnId;
import com.example.kanban.domain.exception.ColumnNotEmptyException;
import com.example.kanban.domain.exception.DuplicateColumnException;
import com.example.kanban.domain.exception.LastColumnException;
import com.example.kanban.domain.exception.WipLimitException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 詳細設計 9.: 列 API のスライス検証（409 系コードと ProblemDetail 形式）。 */
@WebMvcTest(ColumnController.class)
class ColumnControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    KanbanService service;

    private static final UUID COLUMN_ID = UUID.fromString("c91a0000-0000-0000-0000-000000000002");

    @Test
    @DisplayName("F5: 列作成は 201 + Location")
    void createReturnsCreated() throws Exception {
        when(service.addColumn(any())).thenReturn(new ColumnDto(COLUMN_ID, "レビュー", 2, List.of()));

        mockMvc.perform(post("/api/columns")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"レビュー\",\"wipLimit\":2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(COLUMN_ID.toString()))
                .andExpect(jsonPath("$.wipLimit").value(2));
    }

    @Test
    @DisplayName("4.3: wipLimit の範囲外は 400 VALIDATION")
    void wipLimitOutOfRange() throws Exception {
        mockMvc.perform(post("/api/columns")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"レビュー\",\"wipLimit\":101}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.VALIDATION))
                .andExpect(jsonPath("$.properties.fieldErrors[0].field").value("wipLimit"));
    }

    @Test
    @DisplayName("4.3: 空タイトルは 400 VALIDATION")
    void blankTitleFailsValidation() throws Exception {
        mockMvc.perform(post("/api/columns")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.properties.fieldErrors[0].field").value("title"));
    }
    @Test
    @DisplayName("4.3: 列名重複は 409 DUPLICATE_COLUMN（properties.title 付き）")
    void duplicateColumn() throws Exception {
        when(service.addColumn(any())).thenThrow(new DuplicateColumnException("未着手"));

        mockMvc.perform(post("/api/columns")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"未着手\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.DUPLICATE_COLUMN))
                .andExpect(jsonPath("$.properties.title").value("未着手"));
    }

    @Test
    @DisplayName("F6: WIP 上限超過の移動は 409 WIP_LIMIT_EXCEEDED（force 再送の手がかりを返す）")
    void wipLimitExceeded() throws Exception {
        when(service.moveColumn(any(), any()))
                .thenThrow(new WipLimitException(new ColumnId(COLUMN_ID), 3, 3));

        mockMvc.perform(post("/api/columns/" + COLUMN_ID + "/move")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"index\":0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.WIP_LIMIT_EXCEEDED))
                .andExpect(jsonPath("$.properties.wipLimit").value(3))
                .andExpect(jsonPath("$.properties.currentCount").value(3));
    }

    @Test
    @DisplayName("F5: 非空の列削除（reassignTo 無）は 409 COLUMN_NOT_EMPTY")
    void deleteNonEmptyColumn() throws Exception {
        org.mockito.Mockito.doThrow(new ColumnNotEmptyException(new ColumnId(COLUMN_ID), 2))
                .when(service).deleteColumn(any(), any(), any());

        mockMvc.perform(delete("/api/columns/" + COLUMN_ID))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.COLUMN_NOT_EMPTY))
                .andExpect(jsonPath("$.properties.cardCount").value(2));
    }

    @Test
    @DisplayName("F5: 唯一の列の削除は 409 LAST_COLUMN")
    void deleteLastColumn() throws Exception {
        org.mockito.Mockito.doThrow(new LastColumnException(new ColumnId(COLUMN_ID)))
                .when(service).deleteColumn(any(), any(), any());

        mockMvc.perform(delete("/api/columns/" + COLUMN_ID))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.LAST_COLUMN));
    }

    @Test
    @DisplayName("F5: reassignTo が不正な UUID でも 404 NOT_FOUND")
    void unknownReassignTo() throws Exception {
        mockMvc.perform(delete("/api/columns/" + COLUMN_ID).param("reassignTo", "nope"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.NOT_FOUND));
    }

    @Test
    @DisplayName("F5: 名称・WIP の部分更新は 200")
    void patchColumn() throws Exception {
        when(service.updateColumn(any(), any())).thenReturn(new ColumnDto(COLUMN_ID, "検証", 4, List.of()));

        mockMvc.perform(patch("/api/columns/" + COLUMN_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"検証\",\"wipLimit\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("検証"))
                .andExpect(jsonPath("$.wipLimit").value(4));
    }
}

