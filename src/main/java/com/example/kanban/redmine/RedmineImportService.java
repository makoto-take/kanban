package com.example.kanban.redmine;

import com.example.kanban.application.KanbanService;
import com.example.kanban.application.dto.ImportSummaryDto;
import com.example.kanban.application.dto.RedmineImportRequest;
import com.example.kanban.application.dto.RedmineIssueDto;
import com.example.kanban.application.dto.RedmineStatusDto;
import com.example.kanban.domain.CardSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Redmine 連携の応用サービス（詳細設計 11 の拡張点 = 外部システム連携）。
 *
 * <p>連携は <b>片方向（Redmine → ボード）</b>。Redmine 側へは書き戻さない。
 * 取り込みの冪等性はカードの外部参照 {@link CardSource}(REDMINE, issueId) で担保する。
 *
 * <p>設定が欠けている間は {@link RedmineNotConfiguredException}（HTTP 503）を返し、ボード機能には影響しない。
 */
@Service
public class RedmineImportService {

    private static final Logger log = LoggerFactory.getLogger(RedmineImportService.class);

    private final RedmineProperties properties;
    private final RedmineClient client;
    private final RedmineImportMapper mapper;
    private final KanbanService kanban;

    public RedmineImportService(RedmineProperties properties,
                                RedmineClient client,
                                RedmineImportMapper mapper,
                                KanbanService kanban) {
        this.properties = properties;
        this.client = client;
        this.mapper = mapper;
        this.kanban = kanban;
        // 設定ミス（yml のキー表記など）で映射が消えていることに気づけるよう、起動時に実効値を残す。
        if (properties.configured()) {
            log.info("redmine integration enabled: {} statusColumns={} priorityMapping={}",
                    properties.describe(), properties.statusColumns(), properties.priorityMapping());
        } else if (properties.enabled()) {
            log.debug("redmine integration idle: {} (statusColumns={})",
                    properties.describe(), properties.statusColumns());
        }
    }

    // ------------------------------------------------------------- 状態・取得

    /** 連携設定の状態。{@code probe = true} の時だけ実接続を確かめる（失敗しても例外は出さない）。 */
    public RedmineStatusDto status(boolean probe) {
        Integer total = null;
        String lastError = null;
        if (probe && properties.configured()) {
            try {
                total = client.countIssues(RedmineQuery.open(1));
            } catch (RedmineException ex) {
                lastError = ex.getMessage();
                log.warn("redmine probe failed: {}", lastError);
            }
        }
        return new RedmineStatusDto(
                properties.enabled(),
                properties.configured(),
                properties.webhookEnabled(),
                properties.baseUrl(),
                properties.projectId(),
                properties.importLabel(),
                properties.maxIssues(),
                properties.createMissingColumns(),
                properties.updateExisting(),
                // 映射先の列名は重複するので一意化して返す（UI はこの一覧で候補列を出す）
                List.copyOf(new java.util.LinkedHashSet<>(properties.statusColumns().values())),
                total,
                lastError);
    }

    /**
     * 取り込み候補のプレビュー（ボード側の取り込み済みフラグ付き）。
     *
     * <p>{@code q} は Redmine の {@code subject_in} へ渡しつつ、Redmine 側の検索が題名-only なケースが
     * あるため本文・プロジェクト・トラッカーでも絞り込む（クライアント側 2 段フィルタ）。
     */
    public List<RedmineIssueDto> preview(String q, String status, boolean mine, Integer limit) {
        requireConfigured();
        RedmineQuery query = new RedmineQuery(
                q,
                status == null || status.isBlank() ? "open" : status,
                mine,
                clampLimit(limit));
        String needle = q == null || q.isBlank() ? null : q.trim().toLowerCase(Locale.ROOT);
        List<RedmineIssueDto> result = new ArrayList<>();
        for (RedmineIssue issue : client.fetchIssues(query)) {
            if (needle == null || matches(issue, needle)) {
                result.add(toDto(issue));
            }
        }
        return List.copyOf(result);
    }

    /** 単一課題のプレビュー。存在しなければ空。 */
    public Optional<RedmineIssueDto> previewIssue(int issueId) {
        requireConfigured();
        return client.fetchIssue(issueId).map(this::toDto);
    }
    // ------------------------------------------------------------- 取り込み

    /** 検索条件または明示選択で課題を取り込む（幂等。1 回の呼び出しで 1 保存）。 */
    public ImportSummaryDto importIssues(RedmineImportRequest request) {
        requireConfigured();
        boolean updateExisting = request.updateExisting() == null
                ? properties.updateExisting()
                : request.updateExisting();
        boolean createMissingColumns = request.createMissingColumns() == null
                ? properties.createMissingColumns()
                : request.createMissingColumns();

        List<RedmineIssue> issues = selectIssues(request);
        long closedCount = issues.stream().filter(RedmineIssue::closed).count();
        if (closedCount > 0) {
            log.info("importing {} closed redmine issue(s) as requested", closedCount);
        }
        return kanban.importExternal(
                issues.stream().map(issue -> mapper.toCommand(issue, request.columnTitle())).toList(),
                createMissingColumns,
                updateExisting,
                request.expectedVersion());
    }

    /** 1 課題だけを取り込む（Webhook・手動取り込み）。 */
    public ImportSummaryDto importIssue(int issueId, String columnTitle, Long expectedVersion) {
        requireConfigured();
        RedmineIssue issue = client.fetchIssue(issueId)
                .orElseThrow(() -> new RedmineUnavailableException("redmine issue not found: " + issueId, 404, null));
        return kanban.importExternal(
                List.of(mapper.toCommand(issue, columnTitle)),
                properties.createMissingColumns(),
                properties.updateExisting(),
                expectedVersion);
    }

    /**
     * Redmine Webhook（Issue Hook）ペイロードを取り込む。
     *
     * <p>ペイロードに課題本文が含まれるため client を呼ばない ＝ API キー未設定でも動く。
     * トークン検証は Web 層が担う（不一致なら {@link RedmineUnauthorizedException}）。
     */
    public ImportSummaryDto importWebhook(RedmineWebhookPayload payload, Long expectedVersion) {
        if (payload == null) {
            throw new RedmineUnavailableException("redmine webhook payload was empty");
        }
        log.info("redmine webhook event {} for issue #{}", payload.event(), payload.issue().id());
        return kanban.importExternal(
                List.of(mapper.toCommand(payload.issue(), null)),
                properties.createMissingColumns(),
                properties.updateExisting(),
                expectedVersion);
    }

    // ------------------------------------------------------------------ 内部

    private List<RedmineIssue> selectIssues(RedmineImportRequest request) {
        List<Integer> ids = request.issueIds();
        if (ids != null && !ids.isEmpty()) {
            List<RedmineIssue> selected = new ArrayList<>();
            for (Integer id : ids) {
                client.fetchIssue(id)
                        .ifPresentOrElse(selected::add, () -> log.warn("redmine issue {} not found; skipped", id));
            }
            return List.copyOf(selected);
        }
        return client.fetchIssues(new RedmineQuery(
                request.q(),
                request.statusOrDefault(),
                Boolean.TRUE.equals(request.mine()),
                clampLimit(request.limit())));
    }

    /** Redmine 側の検索が弱い環境向けのクライアント側絞り込み（部分一致・大小無視・ID 直指定）。 */
    private static boolean matches(RedmineIssue issue, String needle) {
        String id = String.valueOf(issue.id());
        if (needle.startsWith("#")) {
            return id.equals(needle.substring(1));      // 「#123」は ID 指名だけ
        }
        return id.equals(needle)
                || contains(issue.subject(), needle)
                || contains(issue.description(), needle)
                || contains(issue.project(), needle)
                || contains(issue.tracker(), needle)
                || contains(issue.status(), needle);
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private RedmineIssueDto toDto(RedmineIssue issue) {
        CardSource source = CardSource.redmine(issue.id(), properties.issueUrl(issue.id()));
        Optional<com.example.kanban.domain.CardId> cardId = kanban.cardIdForSource(source);
        return new RedmineIssueDto(
                issue.id(),
                issue.subject(),
                issue.project(),
                issue.tracker(),
                issue.status(),
                issue.priority(),
                issue.assignee(),
                issue.dueDate(),
                source.url(),
                issue.closed(),
                cardId.isPresent(),
                cardId.map(id -> id.value()).orElse(null));
    }

    private int clampLimit(Integer limit) {
        int requested = limit == null ? properties.maxIssues() : limit;
        return Math.max(1, Math.min(requested, properties.maxIssues()));
    }

    private void requireConfigured() {
        if (!properties.configured()) {
            throw new RedmineNotConfiguredException();
        }
    }
}
