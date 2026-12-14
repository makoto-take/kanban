# Kanban アプリケーション 詳細設計書（Spring Boot 版）

- Version: 2.0（Spring Framework 採用版。v1 の JDK 単体案は差し替え）
- Date: 2026-12-13
- 対象: Java プロジェクト（`kanban` モジュール / OpenJDK 26）

---

## 0. 確定した技術スタック

| 項目 | 決定 | バージョン（予定） |
|---|---|---|
| アプリ基盤 | **Spring Boot**（spring-boot-starter-web） | 4.0.x（Spring Framework 7.0.x） |
| 組み込みサーバー | Tomcat（starter-web デフォルト） | Spring Boot 準拠 |
| ビルド | **Maven**（spring-boot-starter-parent） | Maven 3.9+ |
| JSON | **Jackson 3**（Boot 4 の標準。`tools.jackson.*`） | Boot 4 同梱版 |
| バリデーション | spring-boot-starter-validation（Jakarta Validation 3 / Hibernate Validator） | Boot 4 同梱版 |
| パーシスタンス | リポジトリインターフェース + **JSON ファイル保存**（Jackson 使用） | 自前実装 |
| Web UI | REST API + 静的 SPA（HTML/CSS/vanilla JS, fetch + HTML5 D&D） | `src/main/resources/static/` |
| テスト | JUnit 5 + AssertJ + MockMvc + `@SpringBootTest` | Boot 4 の spring-boot-starter-test |
| その他 | actuator（ヘルスチェック） | 任意 |

### 0.1 却下した案と理由

| 案 | 結論 | 理由 |
|---|---|---|
| Spring Data JPA + H2 | **拡張点**（v2） | v1 ではデータ規模が小さく、ファイル保存で十分。移行コストを下げるためリポジトリIFで抽象化する |
| Thymeleaf SSR | 却下 | ドラッグ&ドロップ主体の UX は SPA が実装容易。REST API はどちらにせよ必要 |
| Spring WebFlux / WebMvc functional | 却下 | 同期 IO + ファイル保存で十分。模型（Model-View）が単純な `@RestController` を優先 |
| Spring Data JDBC / R2DBC | 却下 | RDB の価値が v1 にない |
| セキュリティ（認証） | 対象外 | ローカル利用前提。`spring-boot-starter-security` は v2 で追加可能 |

> **要注意（ビルド前に確認）**: Boot 4 系では (1) Jackson 3 へ移行（`com.fasterxml.jackson` ではなく `tools.jackson`）,
> (2) MockMvc 系テスト支援が `spring-boot-starter-webmvc-test` に分離, (3) `@MockBean` の代替（`@MockitoBean`）— の差分があります。

---

## 1. 概要・スコープ

タスク（カード）を列（ステータス）間でドラッグ&ドロップ移動するカンバンボード。

**含める（v1）**: 列 CRUD（WIP 上限込み）／カード CRUD／並び替え・列間移動／検索・絞り込み／
JSON 永続化／オプティミスティック並行制御／ブラウザ UI。
**含まない（v2）**: 複数ボード、認証、WebSocket 同期、RDB 化。

---

## 2. 要件

### 2.1 機能要件

| ID | 要件 |
|---|---|
| F1 | 起動時に既定 3 列（`未着手 / 進行中 / 完了`）でボード生成。永続化ファイルがあれば読込 |
| F2 | カード作成（タイトル必須 1〜200 文字、説明・優先度・ラベル・担当者・締切は任意） |
| F3 | カードの部分更新（PATCH）、削除 |
| F4 | カードの列間移動・列内並び替え（`index` 指定） |
| F5 | 列の追加・名称変更・並び替え・削除（`reassignTo` で移管先指定、未指定で非空なら 409） |
| F6 | 列の WIP 上限。超過移動は 409（`force=true` で回避可） |
| F7 | 検索（q: タイトル+説明 部分一致 / label / priority の絞り込み） |
| F8 | 自動保存と再起動時の復元 |
| F9 | `expectedVersion` 不一致は 409（他のタブ/端末との競合検知） |
| F10 | 全エラーは統一エラーコード + ProblemDetail 形式で返す |

### 2.2 非機能要件

| ID | 要件 |
|---|---|
| NF1 | `mvn spring-boot:run` のみで起動（追加手順なし） |
| NF2 | API 読み取り p95 < 30 ms（ローカル、カード 500 件） |
| NF3 | 保存中のクラッシュでファイル破損しない（temp + ATOMIC_MOVE） |
| NF4 | リクエストボディ上限 1 MB（`server.max-http-request-header-size` + `spring.servlet.multipart` 設定） |
| NF5 | リポジトリIF を通しており、RDB 実装に置き換え可能 |
| NF6 | actuator の `/actuator/health` が生存確認に使える |
| NF7 | ドメイン／リポジトリ／Web 層で合計 30+ の自動テスト |

---

## 3. アーキテクチャ

```
SPA (static: index.html/app.js) ── fetch ──▶ @RestController
                                               │  DTO変換 + @Valid
                                               ▼
                                    KanbanService（トランザクション境界・ロック・version）
                                               │ ドメイン操作
                                               ▼
                                    domain: Board/Column/Card（Spring 非依存の純 POJO）
                                               │
                                               ▼
                              KanbanRepository(IF) ← JsonFileKanbanRepository ← FileStore
```

レイヤ依存ルール: **domain は Spring を import しない**（テスト容易性・将来の RDB 移行対策）。

### 3.1 Maven 構成

```
kanban/
  pom.xml
  src/main/java/com/example/kanban/
    KanbanApplication.java
    config/     KanbanProperties.java        # @ConfigurationProperties("kanban")
    domain/     Board Column Card CardId ColumnId Priority Label
                exception/ NotFoundException ValidationException
                         WipLimitException LastColumnException OptimisticConflictException
    application/ KanbanService
                 dto/ CardDto ColumnDto BoardDto ErrorDto
                      CreateCardRequest UpdateCardRequest MoveRequest
                      CreateColumnRequest UpdateColumnRequest
    persistence/ KanbanRepository(IF) JsonFileKanbanRepository FileStore
    web/         BoardController CardController ColumnHandlerColumnController
                 LabelController ApiErrorControllerAdvice RestErrorCodes
  src/main/resources/
    application.yml
    static/ index.html app.css app.js
  src/test/java/com/example/kanban/
    domain/... persistence/... application/...
    web/ BoardControllerTest(@WebMvcTest) KanbanApiIT(@SpringBootTest)
```

### 3.2 `pom.xml` 骨格（M0 で新規作成）

```xml
<parent>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-parent</artifactId>
  <version>4.0.0</version>   <!-- 時点の最新 4.0.x に更新 -->
</parent>
<properties>
  <java.version>26</java.version>
</properties>
<dependencies>
  <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-web</artifactId></dependency>
  <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-validation</artifactId></dependency>
  <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-actuator</artifactId></dependency>
  <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency>
  <!-- Boot 4: MockMvc スライス用のテストスターターが必要であれば追加 -->
  <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-webmvc-test</artifactId><scope>test</scope></dependency>
</dependencies>
```

### 3.3 既存 IDE モジュールとの整合（M0）

現状の `../.idea/kanban.iml` は「モジュール直下 = ソースフォルダ」構成のため、Maven 化と同時に
`src/main/java`・`src/main/resources`・`src/test/java` をソース/リソースルートとして宣言し直す
（IntelliJ の Maven 連携で自動インポートされる想定。ダメなら `.iml` を直接更新）。

### 3.4 設定（application.yml）

```yaml
server:
  port: ${KANBAN_PORT:8080}
  shutdown: graceful
spring:
  application.name: kanban
  lifecycle.timeout-per-shutdown-phase: 5s
  jackson:
    default-property-inclusion: non_null
    time-zone: UTC
kanban:
  data-file: ${KANBAN_DATA:kanban-data.json}
  board-name: My Board
  schema-version: 1
management:
  endpoints.web.exposure.include: health,info
```

CLI 実行時: `mvn spring-boot:run -Dspring-boot.run.arguments="--kanban.data-file=./my.json --server.port=8081"`

---

## 4. ドメインモデル（Spring 非依存）

### 4.1 構造

```java
class Board {            // 変更可能アグリゲート。Spring アノテーションなし
  UUID id; String name; long version; Instant updatedAt;
  List<Column> columns;
  Optional<Column> column(ColumnId id);
  Optional<Card> card(CardId id);
  Card addCard(ColumnId columnId, ...);
  void updateCard(CardId id, ...);
  void removeCard(CardId id);
  void moveCard(CardId id, ColumnId target, int index, boolean force);
  Column addColumn(String title, int index);
  void renameColumn(ColumnId id, String title);
  void moveColumn(ColumnId id, int index);
  void removeColumn(ColumnId id, ColumnId reassignTo);
  List<Card> search(String q, Set<Label> labels, Set<Priority> priorities);
  void assertVersion(long expected);      // 不一致 → OptimisticConflictException
  // 変更メソッドの最後で version++ / updatedAt 更新
}
class Column { ColumnId id; String title; int wipLimit; /*0=無制限*/ List<Card> cards; }
class Card   { CardId id; String title; String description; Priority priority;
               Set<Label> labels; String assignee; LocalDate dueDate;
               Instant createdAt; Instant updatedAt; }
enum Priority { NONE, LOW, MEDIUM, HIGH, URGENT }   // rank は ordinal
record Label(String name) { /* 正規化: trim + 小文字化 */ }
```

### 4.2 順序戦略

- 列内順序は `List<Card>` の添字そのもの（`position` 列は持たない）。
- 移動 = `remove` + `add(index)`。`index > size` は末尾へ丸め、`index < 0` は 400。
- v2 拡張: 複数端末同時並び替え用に Fractional Index（`orderKey: double`）。

### 4.3 検証

| 層 | 担当 | 例 |
|---|---|---|
| DTO（Jakarta Bean Validation） | `@NotBlank @Size(max=200)` `@Size(max=4000)` `@Size(max=8)` `@PastOrPresent`(dueDate) | 入力形式・必須 |
| ドメイン | 独自ルール・例外 | 列名重複(`DUPLICATE_COLUMN`) / 最終列削除(`LAST_COLUMN`) / WIP 上限(`WIP_LIMIT_EXCEEDED`) / ID 不在(`NOT_FOUND`) / `expectedVersion` 不一致(`VERSION_CONFLICT`) |

---

## 5. REST API 設計

Base: `http://localhost:8080` / `application/json; charset=utf-8`

### 5.1 エンドポイント

| Method | Path | 説明 | 正常時 |
|---|---|---|---|
| GET | `/api/board?q=&label=&priority=&limit=` | ボードスナップショット（絞り込み可） | 200 |
| POST | `/api/cards` | カード作成 | 201 + `Location` |
| GET | `/api/cards/{id}` | カード取得 | 200 |
| PATCH | `/api/cards/{id}` | 部分更新（`expectedVersion` 任意） | 200 |
| DELETE | `/api/cards/{id}` | 削除 | 204 |
| POST | `/api/cards/{id}/move` | 移動（`{columnId,index,force,expectedVersion}`） | 200 |
| POST | `/api/columns` | 列作成 | 201 |
| PATCH | `/api/columns/{id}` | 名称 / WIP 更新 | 200 |
| POST | `/api/columns/{id}/move` | 列並び替え | 200 |
| DELETE | `/api/columns/{id}?reassignTo=c2` | 列削除 | 204 |
| GET | `/api/labels` | ラベル一覧（使用件数付き） | 200 |
| GET | `/actuator/health` | ヘルスチェック | 200 |
| GET | `/` `/app.js` `/app.css` | 静的 SPA（`classpath:/static/`） | 200 |

### 5.2 レスポンス例（`GET /api/board`）

```json
{
  "id": "1f0c...", "name": "My Board", "version": 17,
  "updatedAt": "2026-12-13T09:24:11.512Z",
  "columns": [
    { "id": "c91a", "title": "未着手", "wipLimit": 5,
      "cards": [
        { "id": "a7f3", "title": "ログイン画面の実装",
          "description": "フォーム検証を入れる",
          "priority": "HIGH", "labels": ["ui", "auth"],
          "assignee": "tanaka", "dueDate": "2026-12-20",
          "createdAt": "2026-12-10T02:11:00Z", "updatedAt": "2026-12-13T09:20:04Z" } ] } ]
}
```

### 5.3 エラー形式（RFC 7807 ProblemDetail + `code`）

```json
{ "type": "about:blank", "title": "WIP limit exceeded", "status": 409,
  "detail": "進行中の WIP 上限 3 に達しています",
  "instance": "/api/cards/a7f3/move",
  "code": "WIP_LIMIT_EXCEEDED",
  "properties": { "columnId": "c2b8", "wipLimit": 3 } }
```

| code | HTTP | 起点 |
|---|---|---|
| `VALIDATION` | 400 | Bean Validation / ドメイン検証 |
| `NOT_FOUND` | 404 | 存在しない cardId / columnId |
| `METHOD_NOT_ALLOWED` | 405 | Spring MVC 既定 + Advice 変換 |
| `VERSION_CONFLICT` `WIP_LIMIT_EXCEEDED` `DUPLICATE_COLUMN` `LAST_COLUMN` | 409 | ドメイン例外 |
| `PAYLOAD_TOO_LARGE` | 413 | 1 MB 超過 |
| `INTERNAL` | 500 | 想定外 |

`ApiErrorControllerAdvice (@RestControllerAdvice)` が全例外を `ProblemDetail` + `code` に統一変換し、
`MethodArgumentNotValidException` は `properties.fieldErrors[]` を付与する。

---

## 6. 永続化設計

### 6.1 インターフェース

```java
public interface KanbanRepository {
    Board load() throws IOException;              // 不在時は空の Board を返す
    void save(Board board) throws IOException;    // write-through（集計全体）
}
```

`JsonFileKanbanRepository`（`@Component`）が実装。RDB 移行時は別実装に差し替えるだけで Web/Service は不変。

### 6.2 保存タイミングとアトミック性

1. 起動時（`@EventListener(ApplicationReadyEvent)`）に 1 回ロード
2. `KanbanService` の各 mutation 終了時に `save(board)`（同期）
3. 保存は `kanban-data.json.tmp.<nano>` → `Files.move(..., REPLACE_EXISTING, ATOMIC_MOVE)`、非対応 FS では `.bak` 退避フォールバック
4. `IOException` は 3 回リトライ後 `PersistenceException`（→ 500）。メモリ上の正は維持

### 6.3 Jackson 変換

- **domain には Jackson アノテーションを付けない**。`BoardDto/ColumnDto/CardDto`（record）へ `BoardMapper` で変換し、DTO だけを `ObjectMapper`（Jackson 3）で入出力する。
- ルートに `"schemaVersion": 1` を持ち、`BoardMigrations.migrate(JsonNode)` で将来の移行に対応。
- `Instant` は ISO-8601、`dueDate` は `yyyy-MM-dd`。

---

## 7. 並行・スレッド

- Tomcat ワーカー（既定 200）に対して、`KanbanService` が `ReentrantReadWriteLock` を保持。
  - 読み取り: readLock 内で `BoardDto`（不可変スナップショット）まで作り、ロック外でシリアライズ。
  - 更新: writeLock 内でドメイン変更 → 保存。
- オプティミスティック制御: クライアントは直近 `version` を `expectedVersion` で送る。不一致は `VERSION_CONFLICT`(409) → UI は最新ボードを再取得して競合ダイアログ表示。
- graceful shutdown: 未保存の変更は write-through 済みのため失われない。

---

## 8. 前端面（静的 SPA）

- `src/main/resources/static/{index.html, app.css, app.js}`。ビルド工程なし（ES module + fetch のみ）。
- 画面:

```
[＋カード] [列を追加] [検索] [label▾] [priority▾] [⟳] v17
┌ 未着手 (3/5) ┐ ┌ 進行中 (2/3) ┐ ┌ 完了 (12) ┐      ← 横スクロール
│ ▓ HIGH #ui   │ │ ▓ ...        │ │ ▓ ...     │
│ [カード追加] │ │              │ │           │
└──────────────┘ └──────────────┘ └───────────┘
footer: 保存済み 12:34:11 · 総カード 17
```

- HTML5 Drag&Drop: ドロップ位置に 4px の差し込み線を表示 → `POST /api/cards/{id}/move`
- WIP 超過 409 → 「force で移動」確認後に再送。409(VERSION_CONFLICT) → 更新ダイアログ + 再読込
- 検索は 300 ms デバウンスで `GET /api/board?...`。絞り込み中は列を保持し該当カードのみ表示
- 再描画は `render(board)` 全面再構築 + `scrollLeft`/フォーカス復元（ノード数 < 3000）

---

## 9. テスト戦略

| 層 | 手法 | 代表ケース |
|---|---|---|
| domain | JUnit 5 + AssertJ | 検証不変条件、moveCard（同列順替/跨列/index 丸め）、列削除と reassign、最終列削除、WIP、search AND 条件 |
| persistence | JUnit 5（`@TempDir`） | 往復一致、schemaVersion 移行、tmp ファイル残存なし、不在時ロード |
| application | JUnit 5（Mock repository） | version 単調増加、expectedVersion 不一致 409、force 移動 |
| web | `@WebMvcTest` + MockMvc | バリデーション 400、404、405、ProblemDetail 形式 |
| E2E | `@SpringBootTest(webEnvironment=RANDOM_PORT)` + `TestRestTemplate` | 作成→取得→PATCH→move→削除の一気通貫、WIP 409、再起動復元 |

最低 32 ケース。実行: `mvn test`

---

## 10. マイルストーン

| Phase | 成果物 | 完了条件 |
|---|---|---|
| M0 | `pom.xml` / `KanbanApplication` / `.iml` ルート修正 / `application.yml` | `mvn spring-boot:run` で起動、`/actuator/health` 200 |
| M1 | domain + テスト | ドメインテスト全緑 |
| M2 | persistence + テスト | 往復テスト全緑 |
| M3 | application + web（DTO・Advice・Controller） | `mvn test` 全緑、curl で CRUD 完結 |
| M4 | static SPA（D&D・検索・競合 UX） | ブラウザで全操作可 |
| M5 | README・拡張（H2/JPA 実装, 複数ボード） | 手順 1 コマンド化 |

## 11. トレードオフ / 拡張点

- 集計まるごと保存: 実装最小・大規模時に転送増 → ETag 差分化で対処可
- 単一プロセス前提: 複数プロセス同時起動は非対応 → v2 で `FileChannel.tryLock`
- 順序は添字モデル: 同時並び替えは最終書き込み優先 → Fractional Index へ移行可
- RDB 化は `KanbanRepository` 実装追加のみで可能（`spring-boot-starter-data-jpa` + H2）
```
