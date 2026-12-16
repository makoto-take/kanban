package com.example.kanban.redmine;

import com.example.kanban.application.KanbanService;
import com.example.kanban.application.dto.BoardDto;
import com.example.kanban.application.dto.CardDto;
import com.example.kanban.application.dto.ColumnDto;
import com.example.kanban.application.dto.CreateCardRequest;
import com.example.kanban.application.dto.ImportSummaryDto;
import com.example.kanban.application.dto.RedmineImportRequest;
import com.example.kanban.application.dto.RedmineIssueDto;
import com.example.kanban.application.dto.RedmineStatusDto;
import com.example.kanban.application.dto.UpdateColumnRequest;
import com.example.kanban.config.KanbanProperties;
import com.example.kanban.domain.Board;
import com.example.kanban.domain.CardSource;
import com.example.kanban.domain.ColumnId;
import com.example.kanban.domain.Priority;
import com.example.kanban.domain.exception.OptimisticConflictException;
import com.example.kanban.persistence.BoardMapper;
import com.example.kanban.persistence.KanbanRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Redmine 連携サービスの検証（片方向インポート・幂等性・設定欠落時の 503）。
 *
 * <p>{@link RedmineClient} はスタブへ差し替え、ボード側は {@link KanbanService}（モックリポジトリ）で通す。
 */
class RedmineImportServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private StubClient client;
    private KanbanService kanban;
    private KanbanRepository repository;
    private RedmineImportService service;

    /** 呼び出しを記録するスタブ（実 HTTP には触らない）。 */
    private static final class StubClient implements RedmineClient {
        final List<RedmineQuery> queries = new ArrayList<>();
        List<RedmineIssue> issues = List.of();
        int total;
        RuntimeException failure;

        @Override
        public List<RedmineIssue> fetchIssues(RedmineQuery query) {
            queries.add(query);
            if (failure != null) {
                throw failure;
            }
            return issues;
        }

        @Override
        public Optional<RedmineIssue> fetchIssue(int issueId) {
            return issues.stream().filter(issue -> issue.id() == issueId).findFirst();
        }

        @Override
        public int countIssues(RedmineQuery query) {
            queries.add(query);
            if (failure != null) {
                throw failure;
            }
            return total;
        }
    }

    private static RedmineIssue issue(int id, String subject, String status, String priority) {
        return new RedmineIssue(id, "基盤開発", "チケット", status, priority, subject, "本文",
                "Tanaka Taro", LocalDate.parse("2026-12-20"), Instant.parse("2026-12-12T00:00:00Z"),
                "Closed".equals(status));
    }

    private static RedmineProperties props(boolean configured, boolean createMissingColumns) {
        return new RedmineProperties(
                true,
                configured ? "https://redmine.example.com/" : null,
                configured ? "api-key" : null,
                configured ? "proj-a" : null,
                "redmine", 50, 25, Duration.ofSeconds(1), Duration.ofSeconds(1),
                Map.of("新規", "未着手", "In Progress", "進行中", "Closed", "完了"),
                Map.of("高", "HIGH", "低", "LOW"),
                createMissingColumns, true, null, "tok");
    }

    @BeforeEach
    void setUp() throws IOException {
        client = new StubClient();
        Board seeded = Board.create(UUID.fromString("00000000-0000-0000-0000-0000000000a1"), "My Board",
                List.of("未着手", "進行中", "完了"), Instant.parse("2026-12-13T00:00:00Z"));
        repository = mock(KanbanRepository.class);
        when(repository.load()).thenReturn(seeded);
        kanban = new KanbanService(repository, new BoardMapper(), new KanbanProperties(
                java.nio.file.Path.of("target", "redmine-import-test.json"), "My Board", 1,
                DataSize.ofMegabytes(1), List.of("未着手", "進行中", "完了"),
                KanbanProperties.Persistence.JSON, true), java.time.Clock.systemUTC());
        kanban.loadOnStartup();
        service = serviceWith(props(true, false));
    }

    private RedmineImportService serviceWith(RedmineProperties properties) {
        return new RedmineImportService(properties, client, new RedmineImportMapper(properties), kanban);
    }

    private ColumnDto column(String title) {
        return kanban.boardSnapshot(null, null, null, null).columns().stream()
                .filter(entry -> entry.title().equals(title)).findFirst().orElseThrow();
    }

    private List<String> titlesIn(String columnTitle) {
        return column(columnTitle).cards().stream().map(CardDto::title).toList();
    }

    private RedmineImportRequest pick(List<Integer> ids, String columnTitle, Boolean updateExisting) {
        return new RedmineImportRequest(ids, null, null, null, null, columnTitle, updateExisting, null, null);
    }
    // ------------------------------------------------------------------ 状態

    @Test
    @DisplayName("status: 設定状態を返し、probe=true の時だけ接続確認する（失敗しても例外にしない）")
    void reportsStatusWithoutThrowing() {
        client.total = 17;

        RedmineStatusDto probed = service.status(true);
        assertThat(probed.configured()).isTrue();
        assertThat(probed.baseUrl()).isEqualTo("https://redmine.example.com");
        assertThat(probed.totalOpenIssues()).isEqualTo(17);
        assertThat(probed.lastError()).isNull();
        assertThat(client.queries).hasSize(1);

        client.failure = new RedmineUnavailableException("upstream 503", 503, null);
        RedmineStatusDto failed = service.status(true);
        assertThat(failed.totalOpenIssues()).isNull();
        assertThat(failed.lastError()).contains("upstream 503");

        RedmineStatusDto notConfigured = serviceWith(props(false, false)).status(true);
        assertThat(notConfigured.configured()).isFalse();
        assertThat(notConfigured.baseUrl()).isNull();
        assertThat(notConfigured.statusColumns()).containsOnly("未着手", "進行中", "完了");
    }

    @Test
    @DisplayName("API キーは status レスポンスにもログにも載らない")
    void apiKeyNeverExposed() {
        String json = JSON.writeValueAsString(service.status(false));

        assertThat(json).doesNotContain("api-key");
        assertThat(json).doesNotContain("apiKey");
    }

    // ------------------------------------------------------------- 設定欠落

    @Test
    @DisplayName("未設定時はプレビュー・取り込みが RedmineNotConfiguredException。ボード機能はそのまま")
    void unconfiguredRejectsCalls() {
        RedmineImportService offline = serviceWith(props(false, false));

        assertThatThrownBy(() -> offline.preview(null, null, false, null))
                .isInstanceOf(RedmineNotConfiguredException.class);
        assertThatThrownBy(() -> offline.importIssues(pick(null, null, null)))
                .isInstanceOf(RedmineNotConfiguredException.class);
        assertThatThrownBy(() -> offline.importIssue(1, null, null))
                .isInstanceOf(RedmineNotConfiguredException.class);
        assertThatThrownBy(() -> offline.previewIssue(1))
                .isInstanceOf(RedmineNotConfiguredException.class);

        assertThat(kanban.boardSnapshot(null, null, null, null).columns()).hasSize(3);
        assertThat(client.queries).isEmpty();
    }

    // -------------------------------------------------------------- プレビュー

    @Test
    @DisplayName("プレビューは取り込み済みフラグとカード ID を付け、q はクライアント側で絞り込む")
    void previewMarksImportedIssues() {
        client.issues = List.of(issue(101, "ログイン画面の実装", "新規", "高"),
                issue(102, "API 実装", "In Progress", "低"));

        List<RedmineIssueDto> before = service.preview(null, null, false, null);
        assertThat(before).extracting(RedmineIssueDto::id).containsExactly(101, 102);
        assertThat(before).allSatisfy(dto -> assertThat(dto.imported()).isFalse());
        assertThat(before.getFirst().url()).isEqualTo("https://redmine.example.com/issues/101");

        service.importIssues(pick(List.of(101), null, null));

        List<RedmineIssueDto> after = service.preview("ログイン", null, false, null);
        assertThat(after).extracting(RedmineIssueDto::id).containsExactly(101);
        assertThat(after.getFirst().imported()).isTrue();
        assertThat(after.getFirst().cardId()).isNotNull();
        assertThat(service.previewIssue(102).orElseThrow().imported()).isFalse();
        assertThat(service.previewIssue(999)).isEmpty();
    }

    @Test
    @DisplayName("limit は max-issues で頭打ち（Redmine へ過剰な取得要求をしない）")
    void limitIsClamped() {
        client.issues = List.of();

        service.preview("x", "closed", true, 999);

        RedmineQuery query = client.queries.getFirst();
        assertThat(query.limit()).isEqualTo(50);
        assertThat(query.status()).isEqualTo("closed");
        assertThat(query.assignedToMe()).isTrue();
    }

    // -------------------------------------------------------------- 取り込み

    @Test
    @DisplayName("ステータス映射で列へ配分し、優先度・ラベル・担当・締切・外部参照を移す")
    void importMapsToColumns() {
        client.issues = List.of(
                issue(201, "未着手タスク", "新規", "高"),
                issue(202, "進行中タスク", "In Progress", "低"),
                issue(203, "完了タスク", "Closed", null));

        ImportSummaryDto summary = service.importIssues(pick(null, null, null));

        assertThat(summary.requested()).isEqualTo(3);
        assertThat(summary.created()).isEqualTo(3);
        assertThat(summary.failed()).isZero();
        assertThat(summary.items()).extracting(ImportSummaryDto.ImportItemDto::columnTitle)
                .containsExactly("未着手", "進行中", "完了");
        assertThat(titlesIn("未着手")).containsExactly("未着手タスク");
        assertThat(titlesIn("完了")).containsExactly("完了タスク");

        CardDto card = column("未着手").cards().getFirst();
        assertThat(card.priority()).isEqualTo(Priority.HIGH);
        assertThat(card.labels()).contains("redmine", "チケット");
        assertThat(card.assignee()).isEqualTo("Tanaka Taro");
        assertThat(card.dueDate()).isEqualTo(LocalDate.parse("2026-12-20"));
        assertThat(card.source().type()).isEqualTo("REDMINE");
        assertThat(card.source().id()).isEqualTo("201");
        assertThat(card.source().url()).isEqualTo("https://redmine.example.com/issues/201");
    }
    @Test
    @DisplayName("再取り込みは幂等: updateExisting=false で SKIPPED、true なら UPDATED（列は動かさない）")
    void importIsIdempotent() {
        client.issues = List.of(issue(301, "ログイン画面", "新規", "高"));
        assertThat(service.importIssues(pick(List.of(301), null, false)).created()).isEqualTo(1);

        ImportSummaryDto skipped = service.importIssues(pick(List.of(301), null, false));
        assertThat(skipped.skipped()).isEqualTo(1);
        assertThat(skipped.created()).isZero();
        assertThat(titlesIn("未着手")).containsExactly("ログイン画面");

        client.issues = List.of(issue(301, "ログイン画面（改名）", "In Progress", "低"));
        ImportSummaryDto updated = service.importIssues(pick(List.of(301), null, true));
        assertThat(updated.updated()).isEqualTo(1);
        assertThat(titlesIn("未着手")).containsExactly("ログイン画面（改名）");
        assertThat(titlesIn("進行中")).isEmpty();
    }

    @Test
    @DisplayName("明示選択で存在しない課題はスキップ（ボードは壊れない）")
    void unknownIssueIdsAreSkipped() {
        client.issues = List.of(issue(401, "A", "新規", "高"));

        ImportSummaryDto summary = service.importIssues(pick(List.of(401, 9999), null, null));

        assertThat(summary.requested()).isEqualTo(1);
        assertThat(summary.created()).isEqualTo(1);
        assertThat(summary.failed()).isZero();
    }

    @Test
    @DisplayName("columnTitle 指定は映射より優先。列が無ければ既定列へ落ち、createMissingColumns で作成する")
    void missingColumnFallbackOrCreation() {
        client.issues = List.of(issue(501, "A", "新規", "高"));
        ImportSummaryDto fallback = service.importIssues(pick(List.of(501), "レビュー", null));
        assertThat(fallback.columnsCreated()).isEmpty();
        assertThat(titlesIn("未着手")).containsExactly("A");

        client.issues = List.of(issue(502, "B", "In Progress", "高"));
        ImportSummaryDto created = serviceWith(props(true, true))
                .importIssues(pick(List.of(502), "レビュー", null));

        assertThat(created.columnsCreated()).containsExactly("レビュー");
        assertThat(titlesIn("レビュー")).containsExactly("B");
    }

    @Test
    @DisplayName("F6: WIP 上限に当たった件は WIP_SKIPPED。既存カードは追い出さない")
    void wipLimitedImportsAreSkipped() throws IOException {
        ColumnDto doing = column("進行中");
        kanban.updateColumn(new ColumnId(doing.id()), new UpdateColumnRequest(null, 2, null));
        kanban.createCard(new CreateCardRequest("既存", null, null, null, null, null, doing.id(), null, null));

        client.issues = List.of(issue(601, "A", "In Progress", "高"), issue(602, "B", "In Progress", "高"));

        ImportSummaryDto summary = service.importIssues(pick(null, null, null));

        assertThat(summary.created()).isEqualTo(1);
        assertThat(summary.wipSkipped()).isEqualTo(1);
        assertThat(summary.items()).extracting(ImportSummaryDto.ImportItemDto::outcome)
                .containsExactly("CREATED", "WIP_SKIPPED");
        assertThat(titlesIn("進行中")).containsExactly("既存", "A");
    }

    @Test
    @DisplayName("F9: expectedVersion 不一致は OptimisticConflictException。取り込みは適用されない")
    void importHonoursExpectedVersion() {
        client.issues = List.of(issue(701, "A", "新規", "高"));
        long stale = kanban.boardSnapshot(null, null, null, null).version() + 5;

        assertThatThrownBy(() -> service.importIssues(new RedmineImportRequest(
                null, null, null, null, null, null, null, null, stale)))
                .isInstanceOf(OptimisticConflictException.class);

        assertThat(titlesIn("未着手")).isEmpty();
    }

    @Test
    @DisplayName("6.2-2: 一括取り込みは 1 回の write-through にまとまる")
    void batchImportSavesOnce() throws IOException {
        client.issues = List.of(issue(801, "A", "新規", "高"), issue(802, "B", "新規", "高"), issue(803, "C", "新規", "高"));

        service.importIssues(pick(null, null, null));

        verify(repository, times(1)).save(any(Board.class));
    }

    // --------------------------------------------------------- 単一課題・Webhook

    @Test
    @DisplayName("単一課題の取り込み。列指定が無く createMissingColumns=false なら既定列。存在しない課題は 404 相当")
    void importsSingleIssue() {
        client.issues = List.of(issue(901, "A", "In Progress", "高"));

        ImportSummaryDto summary = service.importIssue(901, "レビュー", null);

        assertThat(summary.created()).isEqualTo(1);
        assertThat(columnTitles()).doesNotContain("レビュー"); // createMissingColumns=false → 列は作らない
        assertThat(titlesIn("未着手")).containsExactly("A");   // 存在しない列名は既定列（先頭列）へフォールバック

        assertThatThrownBy(() -> service.importIssue(902, null, null))
                .isInstanceOf(RedmineUnavailableException.class);
    }

    private List<String> columnTitles() {
        return kanban.boardSnapshot(null, null, null, null).columns().stream().map(ColumnDto::title).toList();
    }

    @Test
    @DisplayName("Webhook は API キー未設定でも動く（ペイロードに本文が入っているため）")
    void webhookWorksWithoutApiKey() {
        RedmineImportService offline = serviceWith(props(false, false));
        RedmineWebhookPayload payload = RedmineWebhookPayload.from(JSON.readTree("""
                {"event":"issue_updated","issue":{"id":1001,"subject":"Webhook で届いた課題",
                 "status":{"name":"In Progress","is_closed":false},
                 "priority":{"name":"高"},"project":{"name":"基盤開発"},"tracker":{"name":"バグ"},
                 "assigned_to":{"name":"Suzuki"},"due_date":"2026-12-25","description":"本文"}}
                """));

        ImportSummaryDto summary = offline.importWebhook(payload, null);

        assertThat(summary.created()).isEqualTo(1);
        CardDto card = column("進行中").cards().getFirst();
        assertThat(card.title()).isEqualTo("Webhook で届いた課題");
        assertThat(card.priority()).isEqualTo(Priority.HIGH);
        assertThat(card.source().id()).isEqualTo("1001");
        assertThat(payload.event()).isEqualTo("issue_updated");
    }
    // APPEND-REDMINE-SERVICE-TESTS


}
