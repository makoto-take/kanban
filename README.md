# Kanban（Spring Boot 版）

ドラッグ＆ドロップでカードを列間移動し、列ヘッダのドラッグでレーン（列）を並べ替えられるカンバンボード。
詳細設計は `docs/KanbanSpringBootDetailedDesign.md`（v2.0 / Spring Boot 4 + Jackson 3 + JSON ファイル永続化）。

## 起動（1 コマンド）

```bash
mvn spring-boot:run
```

- ブラウザ: http://localhost:8080
- ヘルスチェック: http://localhost:8080/actuator/health
- 永続化ファイル: カレントディレクトリの `kanban-data.json`（無ければ既定 3 列で新規作成）

Maven が無い場合は同梱のラッパーを使う。

```bash
./mvnw spring-boot:run                       # Windows: .\mvnw.cmd spring-boot:run
```

### ポート・データファイルの指定

```bash
mvn spring-boot:run -Dspring-boot.run.arguments="--kanban.data-file=./my.json --server.port=8081"
# 環境変数でも指定可: KANBAN_PORT / KANBAN_DATA
```

## 操作方法（ブラウザ / `src/main/resources/static/`）

| 操作 | 手段 | API |
|---|---|---|
| カード移動（列間・列内） | カード本体をドラッグ。縦 4px の差し込み線が挿入位置を示す | `POST /api/cards/{id}/move` |
| **レーン（列）の並べ替え** | **列ヘッダ（⠿）を掴んで横へドラッグ。列間に縦 4px の差し込み線** | `POST /api/columns/{id}/move` |
| レーン並べ替え（代替） | ヘッダの `◀` `▶` ボタン（キーボード・タッチ操作用） | 同上 |
| カード作成 / 編集 | `＋カード` ボタン、カードクリック、列フッタの `カード追加` | `POST /api/cards` / `PATCH /api/cards/{id}` |
| 列の追加 / 名称 / WIP | `列を追加`、タイトルダブルクリック、`(n/limit)` クリック | `POST /api/columns` / `PATCH /api/columns/{id}` |
| 列削除 | ヘッダの `✕`（非空なら移管先を選ぶダイアログ） | `DELETE /api/columns/{id}?reassignTo=` |
| 検索 / 絞り込み | 検索ボックス（300 ms デバウンス）、label / priority セレクト | `GET /api/board?q=&label=&priority=` |

- ドラッグ中はボード端で自動横スクロール。同一位置へドロップしたら no-op（サーバーに送信しない）
- 挿入位置の添字は「被ドラッグ列を除いた残り列の添字」で、サーバーの `Board.moveColumn` / `Board.moveCard` の `index` と同一規約（詳細設計 4.2）
- 409 `WIP_LIMIT_EXCEEDED` は「force で移動」を確認して再送、409 `VERSION_CONFLICT` は競合ダイアログ後に最新ボードを再読込（F9）

## テスト

```bash
mvn test
```

`*Test.java`（domain / persistence / application / WebMvc スライス）と `*IT.java`
（`@SpringBootTest` + `TestRestTemplate` による実サーバー経由 E2E）の両方を実行する。
現在 **110 テスト**（設計 NF7 の 30+ を満たす。H2 / JPA 実装の 11 テストを含む）。

## API

Base: `http://localhost:8080` / `application/json; charset=utf-8`

| Method | Path | 説明 | 正常時 |
|---|---|---|---|
| GET | `/api/board?q=&label=&priority=&limit=` | ボードスナップショット（絞り込み可） | 200 |
| POST | `/api/cards` | カード作成 | 201 + `Location` |
| GET | `/api/cards/{id}` | カード取得 | 200 |
| PATCH | `/api/cards/{id}` | 部分更新（`expectedVersion` 任意） | 200 |
| DELETE | `/api/cards/{id}` | 削除 | 204 |
| POST | `/api/cards/{id}/move` | 移動 `{columnId,index,force,expectedVersion}` | 200 |
| POST | `/api/columns` | 列作成 | 201 |
| PATCH | `/api/columns/{id}` | 名称 / WIP 更新 | 200 |
| POST | `/api/columns/{id}/move` | 列並び替え | 200 |
| DELETE | `/api/columns/{id}?reassignTo=c2` | 列削除 | 204 |
| GET | `/api/labels` | ラベル一覧（使用件数付き） | 200 |
| GET | `/actuator/health` | ヘルスチェック | 200 |
| GET | `/` `/app.js` `/app.css` | 静的 SPA | 200 |

### curl 例

```bash
curl -s localhost:8080/api/board | jq '.version, .columns[].title'

curl -s -X POST localhost:8080/api/cards \
  -H 'Content-Type: application/json' \
  -d '{"title":"ログイン画面の実装","priority":"HIGH","labels":["ui","auth"],"assignee":"tanaka","dueDate":"2026-12-20"}'

curl -s -X POST "localhost:8080/api/cards/<cardId>/move" \
  -H 'Content-Type: application/json' \
  -d '{"columnId":"<columnId>","index":0,"force":false,"expectedVersion":17}'
```

## エラー形式（RFC 7807 + `code`）

```json
{ "type": "about:blank", "title": "WIP limit exceeded", "status": 409,
  "detail": "進行中 の WIP 上限 3 に達しています",
  "instance": "/api/cards/a7f3/move",
  "code": "WIP_LIMIT_EXCEEDED",
  "properties": { "columnId": "c2b8", "wipLimit": 3, "currentCount": 3 } }
```

| code | HTTP | 起点 |
|---|---|---|
| `VALIDATION` | 400 | Bean Validation / ドメイン検証（`properties.fieldErrors[]` 付き） |
| `NOT_FOUND` | 404 | 存在しない cardId / columnId（書式不正 ID もここ） |
| `METHOD_NOT_ALLOWED` | 405 | Spring MVC 既定 → Advice 変換 |
| `VERSION_CONFLICT` | 409 | `expectedVersion` 不一致（F9） |
| `WIP_LIMIT_EXCEEDED` | 409 | WIP 上限超過（`force=true` で回避可） |
| `DUPLICATE_COLUMN` / `LAST_COLUMN` / `COLUMN_NOT_EMPTY` | 409 | 列の制約 |
| `PAYLOAD_TOO_LARGE` | 413 | ボディ 1 MB 超過 |
| `INTERNAL` | 500 | 想定外・保存失敗 |

## 設定（`src/main/resources/application.yml`）

| キー | 既定 | 意味 |
|---|---|---|
| `server.port` | `8080`（`KANBAN_PORT`） | 起動ポート |
| `kanban.data-file` | `kanban-data.json`（`KANBAN_DATA`） | 永続化ファイル |
| `kanban.board-name` | `My Board` | 新規ボード名 |
| `kanban.default-columns` | 未着手 / 進行中 / 完了 | 初回シード列 |
| `kanban.schema-version` | `1` | 永続化スキーマ版数 |
| `kanban.max-request-body-size` | `1MB` | ボディ上限（413） |
| `kanban.persistence` | `json`（`KANBAN_PERSISTENCE`） | 永続化方式（`json` / `h2`） |
| `kanban.import-from-json` | `true` | `h2` 採用時に空 DB へ既存 JSON を取り込む |

## 永続化モード（既定 JSON / 選択で H2）

| モード | 有効化 | 保存先 |
|---|---|---|
| `json`（既定） | — | `kanban-data.json`（tmp + `ATOMIC_MOVE`） |
| `h2` | `-Dspring-boot.run.profiles=h2` または `SPRING_PROFILES_ACTIVE=h2` | `./kanban-db.mv.db`（`KANBAN_DB` で変更可） |

```powershell
# H2 で起動（DB が空なら既存 kanban-data.json を自動で取り込む）
$env:SPRING_PROFILES_ACTIVE = 'h2'
.\mvnw.cmd spring-boot:run

# jar の場合
java -jar target\kanban-0.0.1-SNAPSHOT.jar --spring.profiles.active=h2
```

- 切り替えは `KanbanRepository` 実装の選択だけ（`@ConditionalOnProperty("kanban.persistence")` + `@Primary`）。
  Web 層・サービス層・domain は一切変更しない（NF5）。
- 既定モードでは `spring.autoconfigure.exclude` で DB 自動設定を丸ごと無効化するため、
  JPA / H2 がクラスパスに載っていても DataSource もテーブルも生成されない（`JsonModeKeepsDatabaseDisabledTest` で検証）。
- テーブル構成・差分同期の詳細は `docs/KanbanH2JpaPersistence.md`。

実 HTTP での確認（jar に対して。再実行用スクリプトは `.build/` にある）:

| スクリプト | 結果 |
|---|---|
| `.build/h2-smoke.ps1` | **PASS 29 / FAIL 0** — CRUD・WIP・列削除 + `reassignTo`・`VERSION_CONFLICT`・検索・`/actuator/shutdown` での正常終了→再起動復元・停止後の H2 ファイルへ直接 SELECT（行・`sort_order`・ラベル子テーブル） |
| `.build/h2-import-smoke.ps1` | **PASS 12 / FAIL 0** — JSON モードで作ったボードを `h2` プロファイル起動で自動取り込み（ボード ID・`version`・列 ID・カード位置・ラベル順・WIP が連続） |

## 構成

```
static SPA (index.html / app.js / app.css) ── fetch ──▶ @RestController
                                                          │ @Valid + DTO
                                                          ▼
                                     KanbanService（readWriteLock・version・write-through）
                                                          ▼
                                domain: Board / Column / Card（Spring 非依存の純 POJO）
                                                          ▼
                     KanbanRepository(IF) ← JsonFileKanbanRepository ← FileStore（tmp + ATOMIC_MOVE）
                                          ← JpaKanbanRepository（h2 プロファイル: H2 + Spring Data JPA）
```

- `domain` は Spring / Jackson を import しない。JSON は DTO（`BoardFile` / `BoardDto`）だけが入出力する。
- 保存は集合全体を write-through。`kanban-data.json.tmp.<nano>` → `ATOMIC_MOVE`（非対応 FS では `.bak` 退避）。
- オプティミスティック並行制御: クライアントは直近 `version` を `expectedVersion` で送る（SPA は自動付与）。

## 実測（ローカル / OpenJDK 26・カード 540 件・ボード JSON 約 170 KB）

| 計測 | 結果 | 設計要件 |
|---|---|---|
| `GET /api/board`（全件） | p50 12.6 ms / **p95 20.4 ms** | NF2: p95 < 30 ms ✅ |
| `GET /api/board?q=card-42` | p50 7.4 ms / p95 9.5 ms | 同上 |
| `GET /api/board?label=…&priority=HIGH` | p50 7.3 ms / p95 9.7 ms | 同上 |
| `POST /api/cards`（write-through 保存込み） | p50 11.4 ms / p95 16.1 ms | - |

同一セッション内で計測するため、永続化ファイルを分けて起動した jar に対して PowerShell の
`Invoke-WebRequest` でサンプルを取り、中央値・95 パーセンタイルを集計した。
（初回サンプルは JIT / GC で 100 ms 級になることがあり、ウォームアップ後は上記に収まる。）

## 拡張点

- **RDB 化**: 実装済み（`kanban.persistence=h2`）。`JpaKanbanRepository` が行単位差分同期で
  `kanban_board` / `kanban_column` / `kanban_card` / `kanban_card_label` へ書き、順序は `sort_order` 列。
  SQLite など他 DB へは依存の差し替えと `KanbanRepository` 実装追加のみで対応できる。
- **順序**: 添字モデル。複数端末の同時並び替えが必要なら Fractional Index（`orderKey: double`）へ移行。
- **複数プロセス**: 現状は単一プロセス前提。必要なら `FileChannel.tryLock` を `FileStore` へ追加。
- **差分取得**: 集計まるごと保存のため、大きくなれば ETag / `If-None-Match` で省できる。

## 補足（Spring Boot 4 系で必要だった対応）

- Boot 4 系は `spring-boot-starter-web` ではなく **`spring-boot-starter-webmvc`** が正準名。
- JSON は Jackson 3（`tools.jackson.*`）。
- MockMvc 系は **`spring-boot-starter-webmvc-test`** に分離（`@MockBean` → `@MockitoBean`）。
- `TestRestTemplate` は `spring-boot-resttestclient` 側にあるが、`RestTemplateBuilder` は
  **`spring-boot-starter-restclient`**（test scope）を足さないと条件評価が失敗する。
- `HttpStatus.PAYLOAD_TOO_LARGE` は 413 の定数名が **`CONTENT_TOO_LARGE`** へ変更（エラーコード文字列は `PAYLOAD_TOO_LARGE` のまま）。
