package com.example.kanban.web;

import com.example.kanban.application.dto.BoardDto;
import com.example.kanban.application.dto.CardDto;
import com.example.kanban.application.dto.ImportSummaryDto;
import com.example.kanban.application.dto.RedmineIssueDto;
import com.example.kanban.application.dto.RedmineStatusDto;
import com.example.kanban.domain.CardSource;
import com.example.kanban.domain.Priority;
import com.example.kanban.persistence.KanbanRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Redmine 連携の一気通貫 E2E（詳細設計 9. テスト戦略の E2E 相当）。
 *
 * <p>本物の HTTP サーバー（JDK {@link HttpServer}）を fake Redmine として起動し、
 * {@code HttpRedmineClient}（RestClient）→ {@code RedmineImportService} → {@code KanbanService}
 * → JSON 永続化 → REST レスポンスまでを本物の通信で検証する。
 *
 * <p>検証対象: 認証ヘッダ、ページング（{@code per-page=2} で 3 件を重複なく取得）、
 * ステータス → 列・優先度映射、取り込みの幂等性（新規 / 更新 / スキップ）、
 * Webhook トークン検証（401）、API キーの非漏えい、再起動後の復元（F8）、
 * 上流停止時もボード操作が生き続けること（502 との分離）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RedmineApiIT {

    private static final String API_KEY = "it-secret-redmine-api-key";
    private static final String WEBHOOK_TOKEN = "it-webhook-token";
    /** {@code HttpRedmineClient.API_KEY_HEADER} と同じ名前（パッケージが違うためここでは直書き）。 */
    private static final String API_KEY_HEADER = "X-Redmine-API-Key";
    /** {@code /issues/{id}.json} を拾うためのパターン。 */
    private static final Pattern ISSUE_PATH = Pattern.compile("/issues/(\\d+)\\.json");

    /** 実行ごとに一意な永続化ファイル（開発中の kanban-data.json と干渉させない）。 */
    private static final Path DATA_FILE = Path.of("target", "it-redmine-" + System.nanoTime() + ".json");

    private static final Map<Integer, String> OPEN_ISSUES = new LinkedHashMap<>();
    private static final Map<Integer, String> CLOSED_ISSUES = new LinkedHashMap<>();
    private static final Set<String> SEEN_API_KEYS = ConcurrentHashMap.newKeySet();
    private static final AtomicInteger UPSTREAM_CALLS = new AtomicInteger();

    private static HttpServer fakeRedmine;
    private static int redminePort;

    static {
        OPEN_ISSUES.put(101, issue(101, "新規", "高", "ログイン画面の実装", "フォーム検証を入れる",
                "Tanaka Taro", "2026-12-20", "機能"));
        OPEN_ISSUES.put(102, issue(102, "進行中", "低", "CSV インポートが失敗する", null, null, null, "バグ"));
        OPEN_ISSUES.put(103, issue(103, "新規", "中", "ボードの並び替え仕様", "列をドラッグで並べ替える",
                "Suzuki", null, "機能"));
        CLOSED_ISSUES.put(104, issue(104, "解決", "高", "ログイン失敗時の表示", "メッセージが日本語でない",
                "Tanaka Taro", null, "バグ"));
        // 取り込み対象を明示した場合、閉じた課題も単独取得で拾える（WIP スキップ検証用）
        CLOSED_ISSUES.put(106, issue(106, "クローズ", "低", "差し込み線の位置がずれる", null, "Suzuki", null, "バグ"));

        try {
            fakeRedmine = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            fakeRedmine.createContext("/", new FakeRedmineHandler());
            fakeRedmine.start();
            redminePort = fakeRedmine.getAddress().getPort();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> fakeRedmine.stop(0)));
        } catch (IOException ex) {
            throw new UncheckedIOException("could not start the fake redmine server", ex);
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    KanbanRepository repository;

    @DynamicPropertySource
    static void wireRedmine(DynamicPropertyRegistry registry) {
        registry.add("kanban.data-file", () -> DATA_FILE.toString());
        registry.add("kanban.redmine.base-url", () -> "http://127.0.0.1:" + redminePort);
        registry.add("kanban.redmine.api-key", () -> API_KEY);
        registry.add("kanban.redmine.webhook-token", () -> WEBHOOK_TOKEN);
        // ページングを検証するため 1 ページ 2 件（課題は 3 件）
        registry.add("kanban.redmine.per-page", () -> "2");
        registry.add("kanban.redmine.max-issues", () -> "10");
    }

    private String base() {
        return "http://127.0.0.1:" + port;
    }
    @Test
    @Order(1)
    @DisplayName("status?probe=true: 設定状態と open 課題数（API キーは返さない）")
    void statusProbe() {
        RedmineStatusDto status = rest.getForObject(base() + "/api/redmine/status?probe=true", RedmineStatusDto.class);

        assertThat(status).isNotNull();
        assertThat(status.enabled()).isTrue();
        assertThat(status.configured()).isTrue();
        assertThat(status.webhookEnabled()).isTrue();
        assertThat(status.baseUrl()).isEqualTo("http://127.0.0.1:" + redminePort);
        assertThat(status.totalOpenIssues()).isEqualTo(3);
        assertThat(status.lastError()).isNull();
        assertThat(status.importLabel()).isEqualTo("redmine");
        assertThat(rest.getForObject(base() + "/api/redmine/status?probe=true", String.class))
                .doesNotContain(API_KEY);
    }

    @Test
    @Order(2)
    @DisplayName("候補取得: per-page=2 で 3 件を重複なく取得し、取り込み済みフラグは false")
    void previewPaginatesWithoutDuplicates() {
        List<RedmineIssueDto> issues = preview(null);

        assertThat(issues).extracting(RedmineIssueDto::id).containsExactly(101, 102, 103);
        assertThat(issues).allSatisfy(issue -> {
            assertThat(issue.imported()).isFalse();
            assertThat(issue.cardId()).isNull();
            assertThat(issue.url()).isEqualTo("http://127.0.0.1:" + redminePort + "/issues/" + issue.id());
        });

        // クライアント側の 2 段絞り込み（本文・トラッカー・#ID でも拾える）
        assertThat(preview("csv")).extracting(RedmineIssueDto::id).containsExactly(102);
        assertThat(preview("バグ")).extracting(RedmineIssueDto::id).containsExactly(102);
        assertThat(preview("#103")).extracting(RedmineIssueDto::id).containsExactly(103);
    }

    @Test
    @Order(3)
    @DisplayName("明示選択で取り込み: ステータス → 列、優先度名 → Priority、ラベル付与")
    void importSelectedIssues() {
        ImportSummaryDto summary = postJson("/api/redmine/import",
                Map.of("issueIds", List.of(101, 102)), ImportSummaryDto.class);

        assertThat(summary.requested()).isEqualTo(2);
        assertThat(summary.created()).isEqualTo(2);
        assertThat(summary.updated()).isZero();
        assertThat(summary.failed()).isZero();
        assertThat(summary.items()).extracting(ImportSummaryDto.ImportItemDto::outcome)
                .containsExactly("CREATED", "CREATED");
        assertThat(summary.items()).extracting(ImportSummaryDto.ImportItemDto::columnTitle)
                .containsExactly("未着手", "進行中");

        List<CardDto> imported = importedCards();
        assertThat(imported).hasSize(2);
        CardDto login = cardBySourceId(imported, "101");
        assertThat(login.title()).isEqualTo("ログイン画面の実装");
        assertThat(login.priority()).isEqualTo(Priority.HIGH);            // "高" → HIGH
        assertThat(login.assignee()).isEqualTo("Tanaka Taro");
        assertThat(login.dueDate()).isEqualTo(java.time.LocalDate.parse("2026-12-20"));
        assertThat(login.labels()).contains("redmine");
        assertThat(login.source().type()).isEqualTo("REDMINE");
        assertThat(login.source().url()).isEqualTo("http://127.0.0.1:" + redminePort + "/issues/101");
        assertThat(cardBySourceId(imported, "102").priority()).isEqualTo(Priority.LOW);

        // 取り込みカードは label=redmine で絞り込める（F7 と同一経路）
        BoardDto filtered = rest.getForObject(base() + "/api/board?label=redmine", BoardDto.class);
        assertThat(filtered.columns().stream().flatMap(column -> column.cards().stream()))
                .hasSize(2);
    }

    @Test
    @Order(4)
    @DisplayName("再取り込みは幂等: update-existing=true なら UPDATED、false なら SKIPPED")
    void reimportIsIdempotent() {
        ImportSummaryDto updated = postJson("/api/redmine/import",
                Map.of("issueIds", List.of(101, 102)), ImportSummaryDto.class);
        assertThat(updated.created()).isZero();
        assertThat(updated.updated()).isEqualTo(2);
        assertThat(updated.items()).extracting(ImportSummaryDto.ImportItemDto::outcome)
                .containsExactly("UPDATED", "UPDATED");

        ImportSummaryDto skipped = postJson("/api/redmine/import",
                Map.of("issueIds", List.of(101), "updateExisting", false), ImportSummaryDto.class);
        assertThat(skipped.updated()).isZero();
        assertThat(skipped.skipped()).isEqualTo(1);
        assertThat(skipped.items().get(0).outcome()).isEqualTo("SKIPPED");

        assertThat(importedCards()).hasSize(2);   // 件数が増えない = 重複取り込みなし

        assertThat(preview(null)).filteredOn(issue -> issue.id() == 101 || issue.id() == 102)
                .allSatisfy(issue -> {
                    assertThat(issue.imported()).isTrue();
                    assertThat(issue.cardId()).isNotNull();
                });
    }

    @Test
    @Order(5)
    @DisplayName("単一課題の取り込み: 古い expectedVersion は 409、正しい値なら 200（F9）")
    void singleIssueImportChecksVersion() {
        long current = board().version();

        ResponseEntity<Map> conflict = rest.exchange(
                uri("/api/redmine/issues/103/import?expectedVersion=" + (current - 1)),
                HttpMethod.POST, null, Map.class);
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflict.getBody()).containsEntry("code", "VERSION_CONFLICT");

        ImportSummaryDto summary = postJson(
                "/api/redmine/issues/103/import?columnTitle=" + URLEncoder.encode("進行中", StandardCharsets.UTF_8)
                        + "&expectedVersion=" + current,
                null, ImportSummaryDto.class);
        assertThat(summary.requested()).isEqualTo(1);
        assertThat(summary.created()).isEqualTo(1);
        assertThat(summary.items().get(0).columnTitle()).isEqualTo("進行中");
        assertThat(summary.items().get(0).outcome()).isEqualTo("CREATED");
        assertThat(board().version()).isEqualTo(current + 1);
    }

    @Test
    @Order(6)
    @DisplayName("Webhook: トークン不一致 401、一致なら本文だけで取り込み（上流を呼ばない）")
    void webhookImportsFromPayloadAlone() {
        String payload = "{\"issue\":" + issue(107, "新規", "中", "Webhook で届いた課題",
                "フック経由の取り込み", "Sato", "2027-01-05", "機能") + "}";

        ResponseEntity<Map> rejected = rest.exchange(base() + "/api/redmine/webhook?token=wrong",
                HttpMethod.POST, jsonEntity(payload), Map.class);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(rejected.getBody()).containsEntry("code", "REDMINE_UNAUTHORIZED");

        // ヘッダ形式でも通る。API キーは持たせない（ペイロードに本文があるため不要）
        HttpHeaders headers = jsonHeaders();
        headers.add(RedmineController.WEBHOOK_TOKEN_HEADER, WEBHOOK_TOKEN);
        int upstreamBefore = UPSTREAM_CALLS.get();

        ImportSummaryDto created = postJson("/api/redmine/webhook", new HttpEntity<>(payload, headers), ImportSummaryDto.class);
        assertThat(created.created()).isEqualTo(1);
        assertThat(created.items().get(0).sourceId()).isEqualTo("#107");
        assertThat(UPSTREAM_CALLS.get()).isEqualTo(upstreamBefore);   // client を経由していない

        assertThat(preview(null)).extracting(RedmineIssueDto::id).containsExactly(101, 102, 103);
        assertThat(cardBySourceId(importedCards(), "107").title()).isEqualTo("Webhook で届いた課題");
    }

    @Test
    @Order(7)
    @DisplayName("WIP 上限: 超過分は WIP_SKIPPED に計上するだけ（F6 を force で回避しない）")
    void importRespectsWipLimit() {
        ResponseEntity<Map> created = rest.exchange(base() + "/api/columns",
                HttpMethod.POST, jsonEntity("{\"title\":\"WIP レビュー\",\"wipLimit\":1}"), Map.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ImportSummaryDto summary = postJson("/api/redmine/import",
                Map.of("issueIds", List.of(104, 106), "columnTitle", "WIP レビュー"), ImportSummaryDto.class);

        assertThat(summary.requested()).isEqualTo(2);
        assertThat(summary.created()).isEqualTo(1);
        assertThat(summary.wipSkipped()).isEqualTo(1);
        assertThat(summary.items()).extracting(ImportSummaryDto.ImportItemDto::outcome)
                .containsExactly("CREATED", "WIP_SKIPPED");
        assertThat(summary.items().get(1).reason()).contains("WIP");
        assertThat(summary.items().get(1).cardId()).isNull();
    }

    @Test
    @Order(8)
    @DisplayName("上流障害は 502 REDMINE_UNAVAILABLE。ボード操作は Redmine の生死と無関係")
    void boardOperationsSurviveRedmineOutage() {
        FAIL_MODE.set(true);
        try {
            ResponseEntity<Map> failure = rest.getForEntity(base() + "/api/redmine/issues", Map.class);
            assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
            assertThat(failure.getBody()).containsEntry("code", "REDMINE_UNAVAILABLE");
            assertThat(String.valueOf(failure.getBody())).doesNotContain(API_KEY);

            CardDto card = postJson("/api/cards", Map.of("title", "Redmine 停止中でも作れる"), CardDto.class);
            assertThat(card.id()).isNotNull();
            assertThat(board().columns()).hasSize(4);   // 既定 3 + WIP レビュー
        } finally {
            FAIL_MODE.set(false);
        }
        assertThat(preview(null)).isNotEmpty();
    }

    @Test
    @Order(9)
    @DisplayName("保存・復元（F8）: source 付きカードが残り、API キーはファイルにもレスポンスにも残らない")
    void persistsSourceAndNeverLeaksApiKey() throws IOException {
        com.example.kanban.domain.Board restored = repository.load();
        List<com.example.kanban.domain.Card> sourced = restored.columns().stream()
                .flatMap(column -> column.cards().stream())
                .filter(card -> card.source() != null)
                .toList();

        assertThat(sourced).extracting(card -> card.source().id())
                .containsExactlyInAnyOrder("101", "102", "103", "107", "104");
        assertThat(sourced).allMatch(card -> card.source().isRedmine());
        assertThat(sourced).allMatch(card -> card.source().url() != null);

        String persisted = java.nio.file.Files.readString(DATA_FILE, StandardCharsets.UTF_8);
        assertThat(persisted).doesNotContain(API_KEY).doesNotContain(WEBHOOK_TOKEN);
        assertThat(persisted).contains("\"source\"").contains("REDMINE");

        // 上流には必ず API キーヘッダを載せ、別の値を載せていない
        assertThat(SEEN_API_KEYS).containsExactly(API_KEY);
        assertThat(UPSTREAM_CALLS.get()).isPositive();
    }

    // ------------------------------------------------------------------ ヘルパー

    private static final java.util.concurrent.atomic.AtomicBoolean FAIL_MODE =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private BoardDto board() {
        return Objects.requireNonNull(rest.getForObject(base() + "/api/board", BoardDto.class));
    }

    private List<RedmineIssueDto> preview(String q) {
        String path = "/api/redmine/issues"
                + (q == null ? "" : "?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8));
        ResponseEntity<List<RedmineIssueDto>> response = rest.exchange(uri(path), HttpMethod.GET, null,
                new ParameterizedTypeReference<List<RedmineIssueDto>>() {
                });
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return Objects.requireNonNull(response.getBody());
    }

    /**
     * 絶対 URL を {@link URI} に変換する（クエリの percent エンコードを保つため）。
     *
     * <p><b>注意</b>: {@code TestRestTemplate} へ {@code String} の URL を渡すと URI テンプレートとして
     * 扱うため、済みの percent エンコードが {@code %E9... -> %25E9...} に二重エンコードされる
     * （{@code q=進行中} が化けて絞り込みが空になる）。{@code URI} を渡すとそのまま送信され、
     * サーバー側（Tomcat）は UTF-8 で正しくデコードする。
     */
    private URI uri(String pathAndQuery) {
        return UriComponentsBuilder.fromUriString(base() + pathAndQuery).build(true).toUri();
    }

    private List<CardDto> importedCards() {
        return board().columns().stream().flatMap(column -> column.cards().stream())
                .filter(card -> card.source() != null && "REDMINE".equals(card.source().type()))
                .toList();
    }

    private CardDto cardBySourceId(List<CardDto> cards, String sourceId) {
        return cards.stream()
                .filter(card -> card.source() != null && sourceId.equals(card.source().id()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no card imported from redmine issue #" + sourceId));
    }

    /** POST して 2xx を確認し本文を返す。{@code body} が {@link HttpEntity} ならヘッダ込みで送る。 */
    private <T> T postJson(String path, Object body, Class<T> type) {
        HttpEntity<?> entity = body instanceof HttpEntity<?> already
                ? already
                : new HttpEntity<>(body, jsonHeaders());
        ResponseEntity<T> response = rest.exchange(uri(path), HttpMethod.POST, entity, type);
        assertThat(response.getStatusCode().is2xxSuccessful())
                .withFailMessage("unexpected status for POST " + path + ": " + response.getStatusCode())
                .isTrue();
        return Objects.requireNonNull(response.getBody(), "empty body for POST " + path);
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private HttpEntity<String> jsonEntity(String body) {
        return new HttpEntity<>(body, jsonHeaders());
    }

    // ------------------------------------------------------ fake Redmine のデータ生成

    /** 課題 1 件の JSON 断片。Redmine のフィールド欠損を再現できるよう null 可。 */
    private static String issue(int id, String status, String priority, String subject,
                                String description, String assignee, String dueDate, String tracker) {
        return "{"
                + "\"id\":" + id + ","
                + "\"project\":" + named("demo") + ","
                + "\"tracker\":" + named(tracker) + ","
                + "\"status\":{\"name\":" + text(status) + ",\"is_closed\":" + isClosed(status) + "},"
                + "\"priority\":" + named(priority) + ","
                + "\"subject\":" + text(subject) + ","
                + "\"description\":" + text(description) + ","
                + "\"assigned_to\":" + named(assignee) + ","
                + "\"due_date\":" + text(dueDate) + ","
                + "\"updated_on\":\"2026-12-15T09:00:00Z\""
                + "}";
    }

    private static boolean isClosed(String status) {
        return "解決".equals(status) || "クローズ".equals(status) || "Closed".equals(status);
    }

    private static String named(String name) {
        return name == null ? "null" : "{\"name\":" + text(name) + "}";
    }

    private static String text(String value) {
        return value == null ? "null" : "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String issueJson(int id) {
        String open = OPEN_ISSUES.get(id);
        return open != null ? open : CLOSED_ISSUES.get(id);
    }

    // ------------------------------------------------------ fake Redmine の HTTP ハンドラ

    /**
     * Redmine REST API のまねをするだけのハンドラ。
     *
     * <p>{@code X-Redmine-API-Key} の検証、{@code status_id} による絞り込み、
     * {@code page} / {@code per_page} のページング、{@code /issues/{id}.json} の 404、
     * 上流障害（{@link #FAIL_MODE} が立っている間の 500）を再現する。
     * 実在しない Redmine の挙動を混ぜないため、レスポンスは必ず JSON にする。
     */
    private static final class FakeRedmineHandler implements HttpHandler {

        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            try {
                UPSTREAM_CALLS.incrementAndGet();
                String apiKey = exchange.getRequestHeaders().getFirst(API_KEY_HEADER);
                if (apiKey != null) {
                    SEEN_API_KEYS.add(apiKey);
                }
                if (!API_KEY.equals(apiKey)) {
                    respond(exchange, 401, "{\"errors\":[\"Not authenticated\"]}");
                    return;
                }
                if (FAIL_MODE.get()) {
                    respond(exchange, 500, "{\"errors\":[\"upstream unavailable\"]}");
                    return;
                }
                if (path.equals("/issues.json")) {
                    respond(exchange, 200, listing(queryParams(exchange.getRequestURI().getRawQuery())));
                    return;
                }
                Matcher single = ISSUE_PATH.matcher(path);
                if (single.matches()) {
                    String json = issueJson(Integer.parseInt(single.group(1)));
                    if (json == null) {
                        respond(exchange, 404, "{\"errors\":[\"Not found\"]}");
                    } else {
                        respond(exchange, 200, "{\"issue\":" + json + "}");
                    }
                    return;
                }
                respond(exchange, 404, "{\"errors\":[\"no route for " + path + "\"]}");
            } finally {
                exchange.close();
            }
        }

        /** {@code /issues.json} のページング済みレスポンス。{@code total_count} は必須。 */
        private static String listing(Map<String, String> params) {
            List<String> all = issuesForStatus(params.getOrDefault("status_id", "open"));
            int perPage = Math.max(1, intParam(params, "per_page", 25));
            int page = Math.max(1, intParam(params, "page", 1));
            int from = Math.min((page - 1) * perPage, all.size());
            int to = Math.min(from + perPage, all.size());

            StringBuilder issues = new StringBuilder("[");
            for (int i = from; i < to; i++) {
                if (i > from) {
                    issues.append(',');
                }
                issues.append(all.get(i));
            }
            issues.append(']');
            return "{\"issues\":" + issues
                    + ",\"total_count\":" + all.size()
                    + ",\"offset\":" + from
                    + ",\"limit\":" + perPage + "}";
        }

        private static List<String> issuesForStatus(String statusId) {
            if ("open".equals(statusId)) {
                return new ArrayList<>(OPEN_ISSUES.values());
            }
            if ("closed".equals(statusId)) {
                return new ArrayList<>(CLOSED_ISSUES.values());
            }
            List<String> merged = new ArrayList<>(OPEN_ISSUES.values());   // "*" など
            merged.addAll(CLOSED_ISSUES.values());
            return merged;
        }

        private static Map<String, String> queryParams(String rawQuery) {
            Map<String, String> params = new LinkedHashMap<>();
            if (rawQuery == null || rawQuery.isBlank()) {
                return params;
            }
            for (String pair : rawQuery.split("&")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                params.put(
                        URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
            return params;
        }

        private static int intParam(Map<String, String> params, String name, int fallback) {
            String raw = params.get(name);
            if (raw == null || raw.isBlank()) {
                return fallback;
            }
            try {
                return Integer.parseInt(raw.trim());
            } catch (NumberFormatException ex) {
                return fallback;
            }
        }

        private static void respond(HttpExchange exchange, int status, String body) throws IOException {
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        }
    }
}
