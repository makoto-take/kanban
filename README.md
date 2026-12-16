# Kanban（Spring Boot 版）

ドラッグ＆ドロップでカードを列間移動し、列ヘッダのドラッグでレーン（列）を並べ替えられるカンバンボード。
詳細設計は `docs/KanbanSpringBootDetailedDesign.md`（v2.0 / Spring Boot 4 + Jackson 3 + JSON ファイル永続化）。

## 起動（1 コマンド）

```bash
mvn spring-boot:run
```

- ブラウザ: http://localhost:8080
- ヘルスチェック: http://localhost:8080/actuator/health
- 永続化ファイル: カレントディレクトリの `kanban-data.json`（無ければ既定 6 列＝Redmine ステータスで新規作成）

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
| **Redmine 取り込み** | `Redmine` ボタン → 候補一覧をチェックして `取り込み`（検索・`自分担当のみ` 可） | `GET /api/redmine/issues` / `POST /api/redmine/import` |

- ドラッグ中はボード端で自動横スクロール。同一位置へドロップしたら no-op（サーバーに送信しない）
- 挿入位置の添字は「被ドラッグ列を除いた残り列の添字」で、サーバーの `Board.moveColumn` / `Board.moveCard` の `index` と同一規約（詳細設計 4.2）
- 409 `WIP_LIMIT_EXCEEDED` は「force で移動」を確認して再送、409 `VERSION_CONFLICT` は競合ダイアログ後に最新ボードを再読込（F9）

## テスト

```bash
mvn test
```

`*Test.java`（domain / persistence / application / redmine / WebMvc スライス）と `*IT.java`
（`@SpringBootTest` + `TestRestTemplate` による実サーバー経由 E2E）の両方を実行する。

現在 **169 テスト**（設計 NF7 の 30+ を満たす）:

| 層 | テスト数 |
|---|---|
| domain（Board / Card / Column） | 34 |
| persistence（JSON 往復・FileStore・JPA/H2・既定モードで DB 無効） | 24 |
| application（KanbanService） | 15 |
| **redmine（Issue 解析・マッピング・取り込み・HTTP クライアント実サーバー・WebMvc・E2E）** | 59 |
| web（WebMvc スライス + E2E） | 37 |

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
| GET | `/api/redmine/status?probe=` | 連携設定の状態（`probe=true` で実接続確認） | 200 |
| GET | `/api/redmine/issues?q=&status=&mine=&limit=` | 取り込み候補のプレビュー | 200 |
| GET | `/api/redmine/issues/{issueId}` | 単一課題のプレビュー | 200 |
| POST | `/api/redmine/import` | 一括取り込み（検索条件 or `issueIds`） | 200 |
| POST | `/api/redmine/issues/{issueId}/import` | 単一課題の取り込み | 200 |
| POST | `/api/redmine/webhook?token=` | Redmine Webhook（Issue Hook）受信 | 200 |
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
| `REDMINE_NOT_CONFIGURED` | 503 | `base-url` / `api-key` 未設定で `/api/redmine/*` を呼んだ |
| `REDMINE_UNAUTHORIZED` | 401 | API キー不正（上流 401/403）・Webhook トークン不一致 |
| `REDMINE_UNAVAILABLE` | 502 | Redmine へ到達できない / 上流エラー / JSON が不正（`properties.upstreamStatus` 付き） |
| `INTERNAL` | 500 | 想定外・保存失敗 |

## 設定（`src/main/resources/application.yml`）

| キー | 既定 | 意味 |
|---|---|---|
| `server.port` | `8080`（`KANBAN_PORT`） | 起動ポート |
| `kanban.data-file` | `kanban-data.json`（`KANBAN_DATA`） | 永続化ファイル |
| `kanban.board-name` | `My Board` | 新規ボード名 |
| `kanban.default-columns` | 新規 / 進行中 / 解決 / フィードバック / 終了 / 却下 | 初回シード列（Redmine ステータス対応） |
| `kanban.schema-version` | `2` | 永続化スキーマ版数（`BoardMigrations` で v1→v2 移行） |
| `kanban.max-request-body-size` | `1MB` | ボディ上限（413） |
| `kanban.persistence` | `json`（`KANBAN_PERSISTENCE`） | 永続化方式（`json` / `h2`） |
| `kanban.import-from-json` | `true` | `h2` 採用時に空 DB へ既存 JSON を取り込む |
| `kanban.redmine.enabled` | `true`（`REDMINE_ENABLED`） | 連携機能の総スイッチ |
| `kanban.redmine.base-url` | 空（`REDMINE_URL`） | Redmine のベース URL（**未設定なら連携は停止**） |
| `kanban.redmine.api-key` | 空（`REDMINE_API_KEY`） | アクセストークン / API キー |
| `kanban.redmine.project-id` | 空（`REDMINE_PROJECT`） | 絞り込むプロジェクト ID / 名前 |
| `kanban.redmine.import-label` | `redmine` | 取り込みカードに自動で付けるラベル |
| `kanban.redmine.max-issues` / `per-page` | `50` / `25` | 1 回の取り込み上限・Redmine ページサイズ |
| `kanban.redmine.connect-timeout` / `read-timeout` | `3s` / `10s` | HTTP タイムアウト |
| `kanban.redmine.status-columns` | 新規→新規 など（既定はステータスと同名の列へ 1:1） | Redmine ステータス名 → 取り込み先列（**キーは `"[新規]": 新規` と角括弧で書く**。下記の注意） |
| `kanban.redmine.priority-mapping` | 高→HIGH など | Redmine 優先度名 → `Priority`（同上） |
| `kanban.redmine.create-missing-columns` | `false` | 映射先列が無い時に作るか（`true` で自動作成） |
| `kanban.redmine.update-existing` | `true` | 既に取り込んだ課題の内容を再取り込みで更新するか |
| `kanban.redmine.webhook-token` | 空（`REDMINE_WEBHOOK_TOKEN`） | Webhook 受信の共有トークン（空なら受信無効） |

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

## Redmine 連携（片方向インポート）

Redmine の課題をボードのカードとして取り込む。方向は **Redmine → ボード** のみ
（ボード側の編集を Redmine へ書き戻さない）。`base-url` と `api-key` が揃った時だけ有効になり、
未設定の間は `/api/redmine/*` が 503 `REDMINE_NOT_CONFIGURED` を返すだけでボード機能は影響を受けない。

### 有効化

```powershell
$env:REDMINE_URL     = 'https://redmine.example.com'   # ベース URL（末尾スラッシュなし）
$env:REDMINE_API_KEY = '<Redmine で発行したアクセストークン>'
$env:REDMINE_PROJECT = 'demo'                          # 任意: プロジェクト ID / 名前
.\mvnw.cmd spring-boot:run

# 接続確認（configured / totalIssues / lastError が返る）
curl -s "localhost:8080/api/redmine/status?probe=true"
```

ブラウザでは上部の `Redmine` ボタンが活性化し、候補一覧をチェックして `取り込み` できる
（検索・`自分担当のみ`・`status` 絞り込み可。取り込み済み候補にはチェックが付く）。

### 取り込みの仕組み

| 項目 | 挙動 |
|---|---|
| 重複防止 | カードに `source = {type:"REDMINE", id:"<課題番号>", url}` を保持（`CardSource`）。同一 `source` があれば新規ではなく **更新**。`update-existing=false` なら `SKIPPED` |
| 取り込み先列 | `status-columns`（Redmine ステータス名 → 列名）で決める。未登録名は名称ヒューリスティック（解決系 → 完了 など）、それでも無ければ最初の列。`columnTitle` / `?columnTitle=` で明示指定も可 |
| 優先度 | `priority-mapping`（`"高": HIGH` など）。未登録名は名称から推定、だめなら `NONE` |
| その他移動 | 説明（コードブロック preserving）、担当者、締切、ラベル（トラッカー名 + `import-label`） |
| ラベル | 取り込みカードには必ず `import-label`（既定 `redmine`）を付与。`GET /api/board?label=redmine` で区別できる |
| WIP 上限 | 超過分は force せず `WIP_SKIPPED` として計上するだけ（F6 を守る） |
| 保存 | 1 回の取り込み = 1 回の write-through 保存。返る `version` は一括適用後の値（`expectedVersion` で競合検知も可） |
| 検索 | `q` は `issues.json?q=` で渡しつつ、本文・プロジェクト・トラッカーでもクライアント側で部分一致絞り込みを重ねる（Redmine の検索が弱い環境対策） |
| ページング | `per_page` はページ間で固定（減らすと Redmine の offset 窓がずれて重複・欠落が出る）、`total_count` で打ち切り、`max-issues` で頭打ち |
| カード表示 | 取り込みカードは題名がリンクになり、`source.url`（Redmine 課題ページ）を新タブで開く。`#<課題番号>` バッジ付き |

### レスポンス（`POST /api/redmine/import`）

```json
{ "requested": 3, "created": 2, "updated": 1, "skipped": 0, "wipSkipped": 0, "failed": 0,
  "columnsCreated": ["レビュー中"], "version": 21,
  "items": [
    { "sourceId": "128", "outcome": "CREATED", "cardId": "6a1c…", "columnTitle": "新規" },
    { "sourceId": "129", "outcome": "WIP_SKIPPED", "reason": "WIP limit 3 reached" } ] }
```

`outcome` は `CREATED / UPDATED / SKIPPED / WIP_SKIPPED / FAILED`。

### Webhook（Redmine の Issue Hook）で自動取り込み

Redmine の `設定 → Webhook` で Issue Hook を次の URL に向ける（イベントは issue created / updated / reopened で十分）:

```
http://<host>:8080/api/redmine/webhook?token=<共有トークン>
```

ヘッダ `X-Redmine-Token: <共有トークン>` でも可。ペイロードに課題本文が含まれるため
**API キーは使わない**（`webhook-token` だけで動く）。トークン未設定なら 503、不一致は 401
（定数時間比較で検証）。

```bash
curl -s -X POST "localhost:8080/api/redmine/webhook?token=$TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"issue":{"id":128,"project":{"name":"demo"},"tracker":{"name":"機能"},
       "status":{"name":"新規"},"priority":{"name":"高"},"subject":"ログイン画面の実装",
       "description":"フォーム検証を入れる","due_date":"2026-12-20",
       "assigned_to":{"name":"田中"}}}'
```

### 注意点

- **YAML の映射キーは角括弧で囲む**（`status-columns` / `priority-mapping`）。
  Spring Boot の relaxed binding は非 ASCII や空白を含むキーを素朴に解釈すると落としてしまうため、
  `進行中: レビュー中` ではなく `"[進行中]": レビュー中` と書く。
  取り違えが起きやすいので、起動時に有効な映射を `INFO`（`statusColumns=[...]` / `priorityMapping=[...]`）で
  出力している。空や化けたキーが見えたら設定ミスのサイン。
  `RedmineProperties` 側の `normalizeKeys()` が角括弧を外して trim もするので、`"[x]": y` と `"x": y` の差では落ちない
- API キーはリクエストヘッダにだけ載せる。ログ・エラー消息には上流ステータスしか出さない（`HttpRedmineClientTest` で検証）
- 上流障害は 502 `REDMINE_UNAVAILABLE` に集約。**ボード操作（CRUD・移動）は Redmine の生死と無関係**に動き続ける
- 使わない場合は `REDMINE_ENABLED=false`、または `base-url` を空のままにする（依存・起動コストへの影響なし）
- 取り込みによる列自動作成は既定 off（`DUPLICATE_COLUMN` を避けるため）。必要なら `kanban.redmine.create-missing-columns=true`

## 構成

```
static SPA (index.html / app.js / app.css) ── fetch ──▶ @RestController
                                        │                    │ @Valid + DTO
                          Redmine ボタン│                    ▼
                                        │   KanbanService（readWriteLock・version・write-through）
                                        │                    ▼
                                        │     domain: Board / Column / Card（Spring 非依存の純 POJO）
                                        │                    ▼
                                        │  KanbanRepository(IF) ← JsonFileKanbanRepository ← FileStore（tmp + ATOMIC_MOVE）
                                        │                     ← JpaKanbanRepository（h2 プロファイル: H2 + Spring Data JPA）
                                        ▼
                          RedmineController → RedmineImportService → RedmineImportMapper
                                                            │            （課題 → CardSource 付き変換）
                                                            ▼
                                                    RedmineClient(IF) ← HttpRedmineClient（RestClient + X-Redmine-Api-Key）
```

- `domain` は Spring / Jackson を import しない。JSON は DTO（`BoardFile` / `BoardDto`）だけが入出力する。
- 保存は集合全体を write-through。`kanban-data.json.tmp.<nano>` → `ATOMIC_MOVE`（非対応 FS では `.bak` 退避）。
- オプティミスティック並行制御: クライアントは直近 `version` を `expectedVersion` で送る（SPA は自動付与）。
- `redmine` パッケージは `KanbanService` の `importExternal(...)` 経由でのみボードを変更する
  （＝Redmine 固有のコードが domain・永続化層に漏れない。他システム連携も同じ入口で追加できる）。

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
- **他システム連携**: `CardSource(type, id, url)` と `KanbanService.importExternal(...)` が汎用入口。
  GitHub Issues / Jira などは `RedmineClient` のような IF 実装 + マッパーを足すだけ（board 側のコードは不変）。
- **Redmine 双方向**: 現状は片方向のみ。ボードの列移動を Redmine のステータス変更へ書き戻すには
  `RedmineClient` へ `updateIssue(...)` を足し、カード移動時に `source` を参照して非同期同期する。
  同期競合は `expectedVersion` ではなく Redmine 側の `lock_version` で制御する必要がある。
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
