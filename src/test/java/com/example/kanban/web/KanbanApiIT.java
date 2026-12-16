package com.example.kanban.web;

import com.example.kanban.application.dto.BoardDto;
import com.example.kanban.application.dto.CardDto;
import com.example.kanban.application.dto.ColumnDto;
import com.example.kanban.domain.Board;
import com.example.kanban.domain.Card;
import com.example.kanban.domain.CardId;
import com.example.kanban.persistence.KanbanRepository;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 詳細設計 9. E2E: 実サーバー（ランダムポート）経由の一気通貫シナリオ。
 *
 * <p>永続化ファイルは実行ごとに一意なパスへ退避し、{@code repository.load()} で
 * 再起動後の復元（F8）を確認する。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class KanbanApiIT {

    /** 実行ごとに一意。前の実行や開発中の {@code kanban-data.json} と干渉しない。 */
    private static final Path DATA_FILE = Path.of("target", "it-kanban-" + System.nanoTime() + ".json");

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    KanbanRepository repository;

    @DynamicPropertySource
    static void overrideDataFile(DynamicPropertyRegistry registry) {
        registry.add("kanban.data-file", () -> DATA_FILE.toString());
    }

    @BeforeEach
    void usePatchCapableClient() {
        // JDK の HttpURLConnection は PATCH 不可。java.net.http.HttpClient 基準へ切り替える。
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory(HttpClient.newHttpClient()));
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private ResponseEntity<String> send(HttpMethod method, String path, Object body) {
        return rest.exchange(path, method, new HttpEntity<>(body, jsonHeaders()), String.class);
    }

    private CardDto createCard(String title, UUID columnId, Integer index) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("title", title);
        payload.put("priority", "HIGH");
        payload.put("labels", List.of("ui"));
        if (columnId != null) {
            payload.put("columnId", columnId.toString());
        }
        if (index != null) {
            payload.put("index", index);
        }
        ResponseEntity<CardDto> response =
                rest.postForEntity("/api/cards", new HttpEntity<>(payload, jsonHeaders()), CardDto.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody();
    }

    private BoardDto board() {
        ResponseEntity<BoardDto> response = rest.getForEntity("/api/board", BoardDto.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }
    @SuppressWarnings("unchecked")
    private ResponseEntity<Map<String, Object>> sendMap(HttpMethod method, String path, Object body) {
        return (ResponseEntity<Map<String, Object>>) (ResponseEntity<?>)
                rest.exchange(path, method, new HttpEntity<>(body, jsonHeaders()), Map.class);
    }

    private UUID columnIdByTitle(String title) {
        return board().columns().stream()
                .filter(column -> column.title().equals(title))
                .map(ColumnDto::id)
                .findFirst()
                .orElseThrow();
    }

    @Test
    @Order(1)
    @DisplayName("F1/NF6: 既定 6 列（Redmine ステータス対応）で起動し、actuator health が UP")
    void startsWithDefaultColumnsAndHealth() {
        BoardDto snapshot = board();

        assertThat(snapshot.name()).isEqualTo("My Board");
        assertThat(snapshot.version()).isZero();
        assertThat(snapshot.columns()).extracting(ColumnDto::title)
                .containsExactly("新規", "進行中", "解決", "フィードバック", "終了", "却下");

        ResponseEntity<Map> health = rest.getForEntity("/actuator/health", Map.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).containsEntry("status", "UP");
    }

    @Test
    @Order(2)
    @DisplayName("F2/F3/F4: 作成→取得→PATCH→移動→削除の一気通貫")
    void cardLifecycle() {
        CardDto created = createCard("ログイン画面の実装", null, null);
        assertThat(created.title()).isEqualTo("ログイン画面の実装");
        assertThat(created.priority().name()).isEqualTo("HIGH");
        assertThat(created.labels()).containsExactly("ui");

        ResponseEntity<String> fetched = send(HttpMethod.GET, "/api/cards/" + created.id(), null);
        assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);

        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("title", "ログイン画面の実装（検証込み）");
        patch.put("assignee", "tanaka");
        ResponseEntity<Map<String, Object>> patched = sendMap(HttpMethod.PATCH, "/api/cards/" + created.id(), patch);
        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patched.getBody()).containsEntry("assignee", "tanaka");

        Map<String, Object> move = new LinkedHashMap<>();
        move.put("columnId", columnIdByTitle("進行中").toString());
        move.put("index", 0);
        ResponseEntity<Map<String, Object>> moved = sendMap(HttpMethod.POST, "/api/cards/" + created.id() + "/move", move);
        assertThat(moved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(moved.getBody()).isNotNull();

        ResponseEntity<String> deleted = send(HttpMethod.DELETE, "/api/cards/" + created.id(), null);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<String> gone = send(HttpMethod.GET, "/api/cards/" + created.id(), null);
        assertThat(gone.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(gone.getBody()).contains("\"code\":\"NOT_FOUND\"");
    }

    @Test
    @Order(3)
    @DisplayName("4.3/F10: 空タイトルは 400 VALIDATION + properties.fieldErrors")
    void blankTitleIsValidationError() {
        ResponseEntity<Map<String, Object>> response =
                sendMap(HttpMethod.POST, "/api/cards", Map.of("title", "   "));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody())
                .containsEntry("type", "about:blank")
                .containsEntry("code", RestErrorCodes.VALIDATION)
                .containsEntry("status", 400)
                .containsKey("properties");
        Map<String, Object> properties = (Map<String, Object>) response.getBody().get("properties");
        List<Map<String, Object>> fieldErrors = (List<Map<String, Object>>) properties.get("fieldErrors");
        assertThat(fieldErrors).extracting(entry -> entry.get("field")).contains("title");
    }

    @Test
    @Order(4)
    @DisplayName("F6: WIP 上限超過は 409 WIP_LIMIT_EXCEEDED、force=true で回避できる")
    void wipLimitConflictThenForce() {
        Map<String, Object> columnPayload = new LinkedHashMap<>();
        columnPayload.put("title", "Review IT");
        columnPayload.put("wipLimit", 1);
        ResponseEntity<Map<String, Object>> column = sendMap(HttpMethod.POST, "/api/columns", columnPayload);
        assertThat(column.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Object reviewId = column.getBody().get("id");

        createCard("occupant", UUID.fromString(reviewId.toString()), null);
        CardDto moving = createCard("mover", columnIdByTitle("新規"), null);

        Map<String, Object> blocked = new LinkedHashMap<>();
        blocked.put("columnId", reviewId.toString());
        blocked.put("index", 0);
        ResponseEntity<Map<String, Object>> rejected =
                sendMap(HttpMethod.POST, "/api/cards/" + moving.id() + "/move", blocked);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(rejected.getBody()).containsEntry("code", RestErrorCodes.WIP_LIMIT_EXCEEDED);
        assertThat((Map<String, Object>) rejected.getBody().get("properties"))
                .containsEntry("wipLimit", 1);

        Map<String, Object> forced = new LinkedHashMap<>(blocked);
        forced.put("force", true);
        ResponseEntity<Map<String, Object>> accepted =
                sendMap(HttpMethod.POST, "/api/cards/" + moving.id() + "/move", forced);
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.OK);
    }
    @Test
    @Order(5)
    @DisplayName("F9: expectedVersion 不一致は 409 VERSION_CONFLICT（現行版数を返す）")
    void optimisticVersionConflict() {
        CardDto created = createCard("競合カード", columnIdByTitle("新規"), null);

        Map<String, Object> stale = new LinkedHashMap<>();
        stale.put("title", "他タブからの更新");
        stale.put("expectedVersion", 0L);
        ResponseEntity<Map<String, Object>> rejected =
                sendMap(HttpMethod.PATCH, "/api/cards/" + created.id(), stale);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(rejected.getBody()).containsEntry("code", RestErrorCodes.VERSION_CONFLICT);

        long current = board().version();
        Map<String, Object> fresh = new LinkedHashMap<>();
        fresh.put("title", "正しい版数での更新");
        fresh.put("expectedVersion", current);
        ResponseEntity<Map<String, Object>> accepted =
                sendMap(HttpMethod.PATCH, "/api/cards/" + created.id(), fresh);
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(accepted.getBody()).containsEntry("title", "正しい版数での更新");
    }

    @Test
    @Order(6)
    @DisplayName("F5: 非空列の削除は reassignTo 必須（未指定 409 / 移管なら 204）")
    void columnDeleteNeedsReassignment() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", "Temp IT");
        ResponseEntity<Map<String, Object>> column = sendMap(HttpMethod.POST, "/api/columns", payload);
        UUID tempId = UUID.fromString(column.getBody().get("id").toString());
        createCard("残すカード", tempId, null);

        ResponseEntity<String> blocked = send(HttpMethod.DELETE, "/api/columns/" + tempId, null);
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(blocked.getBody()).contains("\"code\":\"COLUMN_NOT_EMPTY\"");

        ResponseEntity<String> removed = send(HttpMethod.DELETE,
                "/api/columns/" + tempId + "?reassignTo=" + columnIdByTitle("終了"), null);
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(board().columns()).extracting(ColumnDto::title).doesNotContain("Temp IT");
    }

    @Test
    @Order(7)
    @DisplayName("F7: q / label / priority の絞り込みと GET /api/labels の使用件数")
    void searchAndLabelUsage() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", "検索用カード Alpha");
        payload.put("description", "一意な説明 omega");
        payload.put("priority", "URGENT");
        payload.put("labels", List.of("search-it"));
        CardDto tagged = rest.postForEntity("/api/cards", new HttpEntity<>(payload, jsonHeaders()), CardDto.class)
                .getBody();

        ResponseEntity<BoardDto> byQuery = rest.getForEntity("/api/board?q=omega", BoardDto.class);
        assertThat(cardsOf(byQuery.getBody())).extracting(CardDto::id).contains(tagged.id());

        ResponseEntity<BoardDto> byLabelAndPriority =
                rest.getForEntity("/api/board?label=search-it&priority=URGENT", BoardDto.class);
        assertThat(cardsOf(byLabelAndPriority.getBody())).extracting(CardDto::id).contains(tagged.id());

        // 日本語の検索語も届く（UTF-8 クエリ）。TestRestTemplate へは未エンコードの String を渡すと
        // 自前で percent エンコードしてくれるのでブラウザ（URLSearchParams）と同じ挙動になる。
        // ※ 済みの percent エンコードを String で渡すと %25E9... に二重化けるので URI を使うこと。
        ResponseEntity<BoardDto> byJapaneseQuery =
                rest.getForEntity("/api/board?q=検索用", BoardDto.class);
        assertThat(cardsOf(byJapaneseQuery.getBody())).extracting(CardDto::id).contains(tagged.id());

        ResponseEntity<BoardDto> mismatched =
                rest.getForEntity("/api/board?q=omega&label=存在しない", BoardDto.class);
        assertThat(cardsOf(mismatched.getBody())).isEmpty();

        ResponseEntity<List> labels = rest.getForEntity("/api/labels", List.class);
        assertThat(labels.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(labels.getBody()).anySatisfy(entry -> {
            Map<String, Object> usage = (Map<String, Object>) entry;
            assertThat(usage).containsEntry("label", "search-it");
        });
    }

    private static List<CardDto> cardsOf(BoardDto snapshot) {
        return snapshot.columns().stream().flatMap(column -> column.cards().stream()).toList();
    }

    @Test
    @Order(8)
    @DisplayName("F8/NF3: write-through 済みなのでリポジトリ再読込で復元できる")
    void restoresFromPersistedFile() throws Exception {
        CardDto created = createCard("再起動後に残るカード", columnIdByTitle("新規"), null);

        Board restored = repository.load();

        assertThat(restored.card(new CardId(created.id())))
                .get()
                .extracting(Card::title)
                .isEqualTo("再起動後に残るカード");
        assertThat(Files.exists(DATA_FILE)).isTrue();
        assertThat(Files.list(DATA_FILE.getParent())
                .filter(path -> path.getFileName().toString().contains("it-kanban-")
                        && path.getFileName().toString().contains(".tmp."))
                .findAny()).isEmpty();
    }

    @Test
    @Order(9)
    @DisplayName("NF4: 1 MB 超過のボディは 413 PAYLOAD_TOO_LARGE")
    void rejectsOversizedBody() {
        Map<String, Object> oversized = new LinkedHashMap<>();
        oversized.put("title", "x".repeat(2 * 1024 * 1024));

        ResponseEntity<Map<String, Object>> response = sendMap(HttpMethod.POST, "/api/cards", oversized);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(response.getBody()).containsEntry("code", RestErrorCodes.PAYLOAD_TOO_LARGE);
    }

    @Test
    @Order(10)
    @DisplayName("5.3: 未対応メソッドと未知の API パスは ProblemDetail + code")
    void methodNotAllowedAndUnknownApiPath() {
        CardDto created = createCard("メソッド確認", columnIdByTitle("新規"), null);

        ResponseEntity<String> put = send(HttpMethod.PUT, "/api/cards/" + created.id(), Map.of("title", "x"));
        assertThat(put.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(put.getBody()).contains("\"code\":\"METHOD_NOT_ALLOWED\"");

        ResponseEntity<String> unknown = send(HttpMethod.GET, "/api/nope", null);
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(unknown.getBody()).contains("\"code\":\"NOT_FOUND\"");
    }
    @Test
    @Order(11)
    @DisplayName("M4/NF1: 静的 SPA が配信される")
    void servesStaticSpa() {
        ResponseEntity<String> index = rest.getForEntity("/", String.class);
        assertThat(index.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(index.getBody()).contains("<!DOCTYPE html").contains("app.js");

        ResponseEntity<String> script = rest.getForEntity("/app.js", String.class);
        assertThat(script.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> styles = rest.getForEntity("/app.css", String.class);
        assertThat(styles.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @Order(90)
    @DisplayName("4.3: 最後の列は削除できない（LAST_COLUMN）")
    void cannotDeleteTheLastColumn() {
        // 全カードを空にしてから、1 列を残して列を削除していく。
        for (ColumnDto column : board().columns()) {
            for (CardDto card : column.cards()) {
                assertThat(send(HttpMethod.DELETE, "/api/cards/" + card.id(), null)
                        .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
            }
        }
        List<ColumnDto> columns = board().columns();
        for (int i = 0; i < columns.size() - 1; i++) {
            assertThat(send(HttpMethod.DELETE, "/api/columns/" + columns.get(i).id(), null)
                    .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        }

        UUID survivor = board().columns().get(0).id();
        ResponseEntity<String> blocked = send(HttpMethod.DELETE, "/api/columns/" + survivor, null);

        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(blocked.getBody()).contains("\"code\":\"LAST_COLUMN\"");
        assertThat(board().columns()).hasSize(1);
    }
}



