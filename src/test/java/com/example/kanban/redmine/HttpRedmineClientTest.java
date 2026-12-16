package com.example.kanban.redmine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** {@link HttpRedmineClient} の実通信検証（組み込み HTTP サーバーへ実際に投げる）。 */
class HttpRedmineClientTest {

    private static final String API_KEY = "super-secret-api-key";

    private final List<String> requestedQueries = new ArrayList<>();
    private final Map<String, String> receivedHeaders = new ConcurrentHashMap<>();

    private HttpServer server;
    private String baseUrl;

    private volatile int responseStatus = 200;
    private volatile String responseJson = "{\"issues\":[],\"total_count\":0}";
    private volatile boolean paginated;
    private volatile int total = 4;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String rawQuery = exchange.getRequestURI().getRawQuery();
            synchronized (requestedQueries) {
                requestedQueries.add(exchange.getRequestURI().getPath() + "?" + (rawQuery == null ? "" : rawQuery));
            }
            receivedHeaders.put("apiKey", exchange.getRequestHeaders().getFirst(HttpRedmineClient.API_KEY_HEADER));

            String body = paginated ? pageJson(rawQuery) : responseJson;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(responseStatus, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    @DisplayName("API キーヘッダと Redmine クエリパラメータを送る")
    void sendsApiKeyAndQueryParameters() {
        responseJson = """
                {"issues":[{"id":10,"project":{"name":"Demo"},"tracker":{"name":"開発"},
                  "status":{"id":1,"name":"新規"},"priority":{"id":4,"name":"高"},
                  "subject":"ログイン画面の実装","description":"フォーム検証を入れる",
                  "assigned_to":{"id":5,"name":"Tanaka Taro"},"due_date":"2026-12-20",
                  "updated_on":"2026-12-13T09:20:04Z"}],
                 "total_count":1,"offset":0,"limit":25}""";

        List<RedmineIssue> issues =
                client(properties(baseUrl, 50, 25)).fetchIssues(new RedmineQuery(null, "open", true, 50));

        assertThat(issues).singleElement().satisfies(issue -> {
            assertThat(issue.id()).isEqualTo(10);
            assertThat(issue.subject()).isEqualTo("ログイン画面の実装");
            assertThat(issue.status()).isEqualTo("新規");
            assertThat(issue.priority()).isEqualTo("高");
            assertThat(issue.assignee()).isEqualTo("Tanaka Taro");
            assertThat(issue.dueDate()).isEqualTo(LocalDate.parse("2026-12-20"));
        });
        assertThat(receivedHeaders).containsEntry("apiKey", API_KEY);
        assertThat(queries()).hasSize(1);
        assertThat(queries().get(0))
                .startsWith("/issues.json?")
                .contains("project_id=demo")
                .contains("status_id=open")
                .contains("assigned_to_id=me")
                .contains("sort=updated_on:desc")
                .contains("per_page=25")
                .contains("page=1");
    }

    @Test
    @DisplayName("per_page 固定でページングし、limit に到達したら打ち切る（窓がずれず重複しない）")
    void paginatesUntilLimit() {
        paginated = true;
        total = 10;

        List<RedmineIssue> issues = client(properties(baseUrl, 50, 2)).fetchIssues(RedmineQuery.open(5));

        // per_page をページ毎に減らすと Redmine の offset 窓がずれて重複・欠落が出るため固定。
        assertThat(issues).hasSize(5).extracting(RedmineIssue::id).containsExactly(1, 2, 3, 4, 5);
        assertThat(queries()).hasSize(3);
        assertThat(queries()).allMatch(raw -> raw.contains("per_page=2"));
        assertThat(queries().get(2)).contains("page=3");
    }

    @Test
    @DisplayName("total_count まで到達したらページングを終了する（空ページを踏み続けない）")
    void stopsWhenTotalCountReached() {
        paginated = true;
        total = 4;

        List<RedmineIssue> issues = client(properties(baseUrl, 50, 2)).fetchIssues(RedmineQuery.open(50));

        assertThat(issues).hasSize(4);
        assertThat(queries()).hasSize(2);
    }

    @Test
    @DisplayName("max_issues が limit の頭打ちになる")
    void clampsLimitWithMaxIssues() {
        paginated = true;
        total = 100;

        List<RedmineIssue> issues = client(properties(baseUrl, 3, 2)).fetchIssues(RedmineQuery.open(100));

        assertThat(issues).hasSize(3);
    }

    @Test
    @DisplayName("q は Redmine が subject 検索を持たないためクライアント側でも絞る")
    void filtersKeywordOnClientSide() {
        responseJson = """
                {"issues":[{"id":11,"subject":"ログイン画面の実装","status":{"name":"新規"}},
                           {"id":12,"subject":"CSV 出力","description":"ログイン CSV","status":{"name":"新規"}},
                           {"id":13,"subject":"印刷","status":{"name":"新規"}}],
                 "total_count":3}""";

        List<RedmineIssue> issues = client(properties(baseUrl, 50, 25))
                .fetchIssues(new RedmineQuery("ログイン", "open", false, 50));

        assertThat(issues).extracting(RedmineIssue::id).containsExactly(11, 12);
        assertThat(queries().get(0)).doesNotContain("subject_in");
    }

    @Test
    @DisplayName("単一課題取得: 正常時は 1 件 / 404 は空 / 不正 ID は問い合わせない")
    void singleIssueLookup() {
        HttpRedmineClient client = client(properties(baseUrl, 50, 25));

        responseJson = """
                {"issue":{"id":42,"subject":"レビュー対応","status":{"name":"レビュー"},
                          "priority":{"name":"高"},"due_date":"2026-12-25"}}""";
        assertThat(client.fetchIssue(42)).hasValueSatisfying(issue -> {
            assertThat(issue.subject()).isEqualTo("レビュー対応");
            assertThat(issue.dueDate()).isEqualTo(LocalDate.parse("2026-12-25"));
        });
        assertThat(queries().get(0)).startsWith("/issues/42.json?");

        responseStatus = 404;
        responseJson = "{\"errors\":\"Not Found\"}";
        assertThat(client.fetchIssue(43)).isEmpty();
        assertThat(client.fetchIssue(0)).isEmpty();
        assertThat(queries()).hasSize(2);
    }

    @Test
    @DisplayName("countIssues は total_count を返す（status の接続確認が使う）")
    void countIssuesReadsTotalCount() {
        responseJson = "{\"issues\":[{\"id\":1}],\"total_count\":137}";

        assertThat(client(properties(baseUrl, 50, 25)).countIssues(RedmineQuery.open(1))).isEqualTo(137);
        assertThat(queries().get(0)).contains("per_page=1").contains("page=1");
    }

    @Test
    @DisplayName("上流エラーは upstreamStatus 付き REDMINE_UNAVAILABLE（API キーは消息へ載せない）")
    void mapsUpstreamErrors() {
        responseStatus = 401;
        responseJson = "{\"errors\":\"Unauthorized\"}";

        assertThatThrownBy(() -> client(properties(baseUrl, 50, 25)).fetchIssues(RedmineQuery.open(10)))
                .isInstanceOf(RedmineUnavailableException.class)
                .hasMessageContaining("HTTP 401")
                .hasMessageContaining("/issues.json")
                .hasMessageNotContaining(API_KEY)
                .extracting(ex -> ((RedmineUnavailableException) ex).upstreamStatus())
                .isEqualTo(401);
    }

    @Test
    @DisplayName("JSON 以外（プロキシの HTML など）は REDMINE_UNAVAILABLE")
    void rejectsNonJsonBody() {
        responseJson = "<html><body>502 Bad Gateway</body></html>";

        assertThatThrownBy(() -> client(properties(baseUrl, 50, 25)).fetchIssues(RedmineQuery.open(10)))
                .isInstanceOf(RedmineUnavailableException.class)
                .hasMessageContaining("not valid JSON");
    }

    @Test
    @DisplayName("到達できないホストは REDMINE_UNAVAILABLE（ボード機能は止まらない）")
    void unreachableHostIsUnavailable() {
        HttpRedmineClient client = client(new RedmineProperties(true, "http://127.0.0.1:1", API_KEY, null,
                "redmine", 50, 25, Duration.ofMillis(300), Duration.ofMillis(300),
                Map.of(), Map.of(), false, true, null, null));

        assertThatThrownBy(() -> client.fetchIssues(RedmineQuery.open(10)))
                .isInstanceOf(RedmineUnavailableException.class);
    }

    @Test
    @DisplayName("未設定（URL / API キー欠落）は問い合わせ前に REDMINE_NOT_CONFIGURED")
    void notConfiguredShortCircuits() {
        HttpRedmineClient client = client(new RedmineProperties(true, null, null, null,
                "redmine", 50, 25, Duration.ofSeconds(1), Duration.ofSeconds(1),
                Map.of(), Map.of(), false, true, null, null));

        assertThatThrownBy(() -> client.fetchIssues(RedmineQuery.open(10)))
                .isInstanceOf(RedmineNotConfiguredException.class);
        // 単一課題取得も同様に打ち切る（暗黙に空を返すと「課題が無い」と誤解させる）
        assertThatThrownBy(() -> client.fetchIssue(1)).isInstanceOf(RedmineNotConfiguredException.class);
        assertThatThrownBy(() -> client.countIssues(RedmineQuery.open(1)))
                .isInstanceOf(RedmineNotConfiguredException.class);
        assertThat(queries()).isEmpty();
    }

    private HttpRedmineClient client(RedmineProperties properties) {
        return new HttpRedmineClient(properties, RestClient.builder());
    }

    private static RedmineProperties properties(String baseUrl, int maxIssues, int perPage) {
        return new RedmineProperties(true, baseUrl, API_KEY, "demo", "redmine",
                maxIssues, perPage, Duration.ofSeconds(1), Duration.ofSeconds(3),
                Map.of("新規", "未着手"), Map.of("高", "HIGH"), false, true, null, null);
    }

    private List<String> queries() {
        synchronized (requestedQueries) {
            return List.copyOf(requestedQueries);
        }
    }

    /** 要求された per_page / page に応じて課題を生成する（total_count = {@code total}）。 */
    private String pageJson(String rawQuery) {
        int perPage = intParam(rawQuery, "per_page", 25);
        int page = intParam(rawQuery, "page", 1);
        List<String> issues = new ArrayList<>();
        int firstIndex = (page - 1) * perPage;
        for (int i = 0; i < perPage && firstIndex + i < total; i++) {
            int id = firstIndex + i + 1;
            issues.add("{\"id\":" + id + ",\"subject\":\"issue-" + id + "\",\"status\":{\"name\":\"新規\"}}");
        }
        return "{\"issues\":[" + String.join(",", issues) + "],\"total_count\":" + total + "}";
    }

    private static int intParam(String rawQuery, String name, int fallback) {
        if (rawQuery == null) {
            return fallback;
        }
        for (String pair : rawQuery.split("&")) {
            int split = pair.indexOf('=');
            if (split > 0 && pair.substring(0, split).equalsIgnoreCase(name)) {
                try {
                    return Integer.parseInt(pair.substring(split + 1));
                } catch (NumberFormatException ex) {
                    return fallback;
                }
            }
        }
        return fallback;
    }
}
