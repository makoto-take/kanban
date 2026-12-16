package com.example.kanban.web;

import com.example.kanban.application.dto.ImportSummaryDto;
import com.example.kanban.application.dto.RedmineImportRequest;
import com.example.kanban.application.dto.RedmineIssueDto;
import com.example.kanban.application.dto.RedmineStatusDto;
import com.example.kanban.domain.exception.NotFoundException;
import com.example.kanban.redmine.RedmineImportService;
import com.example.kanban.redmine.RedmineNotConfiguredException;
import com.example.kanban.redmine.RedmineProperties;
import com.example.kanban.redmine.RedmineUnauthorizedException;
import com.example.kanban.redmine.RedmineWebhookPayload;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * Redmine 連携 API（片方向インポート）。
 *
 * <pre>
 * GET  /api/redmine/status            連携設定の状態（probe=true で接続確認）
 * GET  /api/redmine/issues            取り込み候補のプレビュー
 * GET  /api/redmine/issues/{id}       単一課題のプレビュー
 * POST /api/redmine/import            検索条件 or 明示選択で一括取り込み
 * POST /api/redmine/issues/{id}/import 単一課題の取り込み
 * POST /api/redmine/webhook           Redmine Webhook（Issue Hook）受信
 * </pre>
 *
 * <p>API キーはレスポンスに一切載せない。設定欠落時は 503 {@code REDMINE_NOT_CONFIGURED}。
 */
@RestController
@RequestMapping("/api/redmine")
public class RedmineController {

    /** Webhook 認証に使うヘッダ名（Redmine の Webhook 設定で追加できるヘッダ）。 */
    public static final String WEBHOOK_TOKEN_HEADER = "X-Redmine-Token";

    private final RedmineImportService service;
    private final RedmineProperties properties;

    public RedmineController(RedmineImportService service, RedmineProperties properties) {
        this.service = service;
        this.properties = properties;
    }

    /** 連携状態（UI のボタン活性判定に使う）。 */
    @GetMapping("/status")
    public RedmineStatusDto status(@RequestParam(name = "probe", required = false, defaultValue = "false") boolean probe) {
        return service.status(probe);
    }

    /** 取り込み候補の一覧（ボード側で取り込み済みかどうかも付ける）。 */
    @GetMapping("/issues")
    public List<RedmineIssueDto> issues(@RequestParam(name = "q", required = false) String q,
                                        @RequestParam(name = "status", required = false) String status,
                                        @RequestParam(name = "mine", required = false, defaultValue = "false") boolean mine,
                                        @RequestParam(name = "limit", required = false) Integer limit) {
        return service.preview(q, status, mine, limit);
    }

    /** 単一課題のプレビュー。見つからなければ 404 {@code NOT_FOUND}。 */
    @GetMapping("/issues/{id}")
    public RedmineIssueDto issue(@PathVariable int id) {
        return service.previewIssue(id)
                .orElseThrow(() -> new NotFoundException("redmine issue not found: " + id));
    }

    /** 一括取り込み（幂等）。WIP 上限に当たった件はスキップ計上するだけ。 */
    @PostMapping("/import")
    public ImportSummaryDto importIssues(@Valid @RequestBody RedmineImportRequest request) {
        return service.importIssues(request);
    }

    /** 単一課題の取り込み。 */
    @PostMapping("/issues/{id}/import")
    public ImportSummaryDto importIssue(@PathVariable int id,
                                        @RequestParam(name = "columnTitle", required = false) String columnTitle,
                                        @RequestParam(name = "expectedVersion", required = false) Long expectedVersion) {
        return service.importIssue(id, columnTitle, expectedVersion);
    }

    /**
     * Redmine Webhook 受信（Redmine 側の Webhook 設定で URL に {@code ?token=} かヘッダを載せる）。
     *
     * <p>トークン不一致・未設定はそれぞれ 401 {@code REDMINE_UNAUTHORIZED} / 503 {@code REDMINE_NOT_CONFIGURED}。
     */
    @PostMapping("/webhook")
    public ResponseEntity<ImportSummaryDto> webhook(
            @RequestBody JsonNode payload,
            @RequestHeader(name = WEBHOOK_TOKEN_HEADER, required = false) String headerToken,
            @RequestParam(name = "token", required = false) String queryToken,
            @RequestParam(name = "expectedVersion", required = false) Long expectedVersion) {
        if (!properties.webhookEnabled()) {
            throw new RedmineNotConfiguredException(
                    "redmine webhook is disabled (set kanban.redmine.webhook-token)");
        }
        verifyToken(headerToken, queryToken);
        ImportSummaryDto summary = service.importWebhook(RedmineWebhookPayload.from(payload), expectedVersion);
        return ResponseEntity.ok(summary);
    }

    /** トークンは定数時間比較（タイミング側信道を避ける）。 */
    private void verifyToken(String headerToken, String queryToken) {
        String provided = headerToken != null && !headerToken.isBlank() ? headerToken : queryToken;
        if (provided == null || provided.isBlank()) {
            throw new RedmineUnauthorizedException();
        }
        byte[] expected = properties.webhookToken().getBytes(StandardCharsets.UTF_8);
        byte[] actual = provided.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new RedmineUnauthorizedException();
        }
    }
}
