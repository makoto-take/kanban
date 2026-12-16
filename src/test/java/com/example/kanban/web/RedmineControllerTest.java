package com.example.kanban.web;

import com.example.kanban.application.dto.ImportSummaryDto;
import com.example.kanban.application.dto.RedmineImportRequest;
import com.example.kanban.application.dto.RedmineIssueDto;
import com.example.kanban.application.dto.RedmineStatusDto;
import com.example.kanban.redmine.RedmineImportService;
import com.example.kanban.redmine.RedmineNotConfiguredException;
import com.example.kanban.redmine.RedmineProperties;
import com.example.kanban.redmine.RedmineUnavailableException;
import com.example.kanban.redmine.RedmineWebhookPayload;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Redmine 連携 API のスライス検証（詳細設計 9. の拡張）。
 *
 * <p>連携クライアントはモックし、HTTP 契約（ステータスコード・ProblemDetail + code・トークン検査）だけを見る。
 */
@WebMvcTest(RedmineController.class)
class RedmineControllerTest {

    private static final UUID CARD_ID = UUID.fromString("a7f30000-0000-0000-0000-000000000003");

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    RedmineImportService service;

    /** 設定レコードはモックせず実体を注入する（{@code webhookEnabled()} 等の振る舞いをそのまま使うため）。 */
    @TestConfiguration(proxyBeanMethods = false)
    static class RedmineConfig {

        @Bean
        RedmineProperties redmineProperties() {
            return new RedmineProperties(
                    true,
                    "https://redmine.example.com/",
                    "super-secret-api-key",
                    "demo",
                    "redmine",
                    50,
                    25,
                    Duration.ofSeconds(3),
                    Duration.ofSeconds(10),
                    Map.of("新規", "未着手", "進行中", "進行中"),
                    Map.of("急ぎ", "URGENT"),
                    false,
                    true,
                    null,
                    "webhook-secret");
        }
    }

    private RedmineStatusDto statusDto(Integer totalOpen, String lastError) {
        return new RedmineStatusDto(true, true, true, "https://redmine.example.com", "demo", "redmine",
                50, false, true, List.of("未着手", "進行中"), totalOpen, lastError);
    }

    private RedmineIssueDto issueDto(boolean imported) {
        return new RedmineIssueDto(123, "ログイン画面の実装", "Demo", "開発", "新規", "急ぎ", "tanaka",
                LocalDate.parse("2026-12-20"), "https://redmine.example.com/issues/123",
                false, imported, imported ? CARD_ID : null);
    }

    private ImportSummaryDto summary() {
        return new ImportSummaryDto(1, 1, 0, 0, 0, 0, List.of("レビュー"), 18L,
                List.of(new ImportSummaryDto.ImportItemDto("123", "CREATED", CARD_ID, "未着手", null)));
    }

    @Test
    @DisplayName("GET /api/redmine/status: 設定を返す（API キーはレスポンスに載せない）")
    void statusReflectsSettings() throws Exception {
        when(service.status(false)).thenReturn(statusDto(null, null));

        mockMvc.perform(get("/api/redmine/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.webhookEnabled").value(true))
                .andExpect(jsonPath("$.baseUrl").value("https://redmine.example.com"))
                .andExpect(jsonPath("$.projectId").value("demo"))
                .andExpect(jsonPath("$.importLabel").value("redmine"))
                .andExpect(jsonPath("$.maxIssues").value(50))
                .andExpect(jsonPath("$.totalOpenIssues").doesNotExist())
                .andExpect(jsonPath("$.apiKey").doesNotExist());
    }

    @Test
    @DisplayName("GET /api/redmine/status?probe=true: 接続確認の失敗は lastError に残す")
    void statusProbeReportsError() throws Exception {
        when(service.status(true))
                .thenReturn(statusDto(null, "redmine unreachable: 404 from GET /issues.json"));

        mockMvc.perform(get("/api/redmine/status").param("probe", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalOpenIssues").doesNotExist())
                .andExpect(jsonPath("$.lastError").value("redmine unreachable: 404 from GET /issues.json"));

        verify(service).status(eq(true));
    }

    @Test
    @DisplayName("GET /api/redmine/issues: 検索条件を受け渡し、取り込み済み情報を返す")
    void previewsIssues() throws Exception {
        when(service.preview(eq("login"), eq("open"), eq(true), eq(10))).thenReturn(List.of(issueDto(true)));

        mockMvc.perform(get("/api/redmine/issues")
                        .param("q", "login")
                        .param("status", "open")
                        .param("mine", "true")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(123))
                .andExpect(jsonPath("$[0].subject").value("ログイン画面の実装"))
                .andExpect(jsonPath("$[0].imported").value(true))
                .andExpect(jsonPath("$[0].cardId").value(CARD_ID.toString()))
                .andExpect(jsonPath("$[0].url").value("https://redmine.example.com/issues/123"));
    }

    @Test
    @DisplayName("GET /api/redmine/issues/{id}: 見つからなければ 404 NOT_FOUND")
    void singleIssueNotFound() throws Exception {
        when(service.previewIssue(999)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/redmine/issues/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.NOT_FOUND))
                .andExpect(jsonPath("$.detail").value("redmine issue not found: 999"));
    }

    @Test
    @DisplayName("POST /api/redmine/import: 明示選択の一括取り込みサマリーを返す")
    void importsSelectedIssues() throws Exception {
        when(service.importIssues(any(RedmineImportRequest.class))).thenReturn(summary());

        mockMvc.perform(post("/api/redmine/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"issueIds":[123],"columnTitle":"レビュー","expectedVersion":17}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requested").value(1))
                .andExpect(jsonPath("$.created").value(1))
                .andExpect(jsonPath("$.version").value(18))
                .andExpect(jsonPath("$.columnsCreated[0]").value("レビュー"))
                .andExpect(jsonPath("$.items[0].sourceId").value("123"))
                .andExpect(jsonPath("$.items[0].outcome").value("CREATED"))
                .andExpect(jsonPath("$.items[0].cardId").value(CARD_ID.toString()));
    }

    @Test
    @DisplayName("POST /api/redmine/import: status 書式不正は 400 VALIDATION（fieldErrors 付き）")
    void rejectsInvalidStatusPattern() throws Exception {
        mockMvc.perform(post("/api/redmine/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status":"anything"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.VALIDATION))
                .andExpect(jsonPath("$.properties.fieldErrors[0].field").value("status"));

        verify(service, never()).importIssues(any());
    }

    @Test
    @DisplayName("POST /api/redmine/import: limit 0 は 400、issueIds の 0 番地も 400")
    void rejectsOutOfRangeValues() throws Exception {
        mockMvc.perform(post("/api/redmine/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"limit":0}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.properties.fieldErrors[0].field").value("limit"));

        mockMvc.perform(post("/api/redmine/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"issueIds":[0]}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.properties.fieldErrors[0].field").exists());
    }

    @Test
    @DisplayName("POST /api/redmine/issues/{id}/import: columnTitle / expectedVersion を受け渡す")
    void importsSingleIssue() throws Exception {
        when(service.importIssue(eq(123), eq("レビュー"), eq(17L))).thenReturn(summary());

        mockMvc.perform(post("/api/redmine/issues/123/import")
                        .param("columnTitle", "レビュー")
                        .param("expectedVersion", "17"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(1));
    }

    @Test
    @DisplayName("POST /api/redmine/webhook: トークン未指定・不一致は 401 REDMINE_UNAUTHORIZED")
    void webhookRejectsMissingOrWrongToken() throws Exception {
        mockMvc.perform(post("/api/redmine/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.REDMINE_UNAUTHORIZED));

        mockMvc.perform(post("/api/redmine/webhook")
                        .header(RedmineController.WEBHOOK_TOKEN_HEADER, "wrong")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.REDMINE_UNAUTHORIZED));

        verify(service, never()).importWebhook(any(), any());
    }

    @Test
    @DisplayName("POST /api/redmine/webhook: ヘッダ / クエリのトークンが一致すれば取り込む")
    void webhookAcceptsTokens() throws Exception {
        when(service.importWebhook(any(RedmineWebhookPayload.class), eq(17L))).thenReturn(summary());

        mockMvc.perform(post("/api/redmine/webhook")
                        .header(RedmineController.WEBHOOK_TOKEN_HEADER, "webhook-secret")
                        .param("expectedVersion", "17")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requested").value(1));

        verify(service).importWebhook(any(RedmineWebhookPayload.class), eq(17L));
    }

    @Test
    @DisplayName("連携未設定は 503 REDMINE_NOT_CONFIGURED、到達不可は 502 REDMINE_UNAVAILABLE")
    void reportsIntegrationFailures() throws Exception {
        when(service.preview(any(), any(), anyBoolean(), any()))
                .thenThrow(new RedmineNotConfiguredException());
        mockMvc.perform(get("/api/redmine/issues"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.REDMINE_NOT_CONFIGURED));

        when(service.previewIssue(123))
                .thenThrow(new RedmineUnavailableException("redmine rejected the request", 401, null));
        mockMvc.perform(get("/api/redmine/issues/123"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value(RestErrorCodes.REDMINE_UNAVAILABLE))
                .andExpect(jsonPath("$.properties.upstreamStatus").value(401));
    }

    private static String webhookBody() {
        return """
                {
                  "event": "issue_create",
                  "issue": {
                    "id": 123,
                    "project": {"id": 1, "name": "Demo", "identifier": "demo"},
                    "tracker": {"id": 2, "name": "開発"},
                    "status": {"id": 1, "name": "新規"},
                    "priority": {"id": 4, "name": "急ぎ"},
                    "subject": "ログイン画面の実装",
                    "description": "フォーム検証を入れる",
                    "assigned_to": {"id": 5, "name": "tanaka"},
                    "due_date": "2026-12-20"
                  }
                }""";
    }
}


