# 永続化の拡張: H2 + Spring Data JPA（設計書 11 の拡張点）

- Version: 1.0
- Date: 2026-12-14
- 対象: `src/main/java/com/example/kanban/persistence/jpa/`
- 前提: 本体の詳細設計は `KanbanSpringBootDetailedDesign.md`（v2.0）を参照

---

## 1. 目的と方針

本体設計 0.1 で「v2 の拡張点」とされた RDB 化を実装したもの。
**Web 層・サービス層・domain は一切変更せず**、`KanbanRepository` の実装を差し替えるだけで RDB で動く（設計 NF5）。

```
KanbanRepository (IF)
 ├─ JsonFileKanbanRepository  … 既定（kanban.persistence=json）
 └─ JpaKanbanRepository       … kanban.persistence=h2 のとき @Primary で優先
```

選別は条件注釈だけで行う。

```java
@Repository
@Primary
@ConditionalOnProperty(name = "kanban.persistence", havingValue = "h2")
public class JpaKanbanRepository implements KanbanRepository { ... }
```

`JsonFileKanbanRepository` は常に Bean として残る（H2 モードでの JSON 取り込みに使うため、`@Conditional` は付けない）。

### 1.1 既定モードの起動コストをゼロに保つ

`spring-boot-starter-data-jpa` と H2 をクラスパスへ載せると、Boot は自動的に DataSource・
EntityManagerFactory・テーブルを作り込む。既定（JSON）モードでそれを発生させないため、
`application.yml` の上位セクションで自動設定を除外し、`h2` プロファイルで解除する。

```yaml
spring:
  autoconfigure:
    exclude:                       # 既定（json）: DB を作らない
      - org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
      - org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration
      - org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration
      - org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration
      - org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration
---
spring:
  config:
    activate:
      on-profile: h2
  autoconfigure:
    exclude: []                    # h2 プロファイルで解除
```

> Boot 4 系は自動設定がモジュール別 jar へ分割されているため、クラス名は実 Jar から確認した
> （`org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration` など）。

この挙動は `JsonModeKeepsDatabaseDisabledTest`（2 ケース）で固定する。
依存を載せたまま `DataSource`・`entityManagerFactory`・`transactionManager` が存在しないことを検証する。

---

## 2. 起動方法

```powershell
# Maven
.\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=h2

# jar（プロファイル指定）
java -jar target\kanban-0.0.1-SNAPSHOT.jar --spring.profiles.active=h2

# 環境変数でも切り替え可
$env:SPRING_PROFILES_ACTIVE = 'h2'
$env:KANBAN_DB = 'jdbc:h2:file:./data/kanban'   # DB URL（既定 jdbc:h2:file:./kanban-db）
```

`KANBAN_PERSISTENCE=h2` だけでも実装は選択されるが、DataSource 設定は `h2` プロファイル側にあるため
**プロファイル指定を推奨**する（`kanban.persistence` は実装選択、`h2` プロファイルは接続設定、という役割分担）。

生成ファイル: `./kanban-db.mv.db`（`.gitignore` 済み）。

### 2.1 既存 JSON の自動取り込み

`load()` は board 行が無いとき 1 度だけ `JsonFileKanbanRepository.load()` を呼んで復元する。
（`kanban.import-from-json=true` が既定。`false` にすると空のボードから始まる。）

```
kanban-db に board 行なし
  └─ kanban-data.json を読む
       ├─ 列がある / version>0 → 行を作って H2 へ同期し、そのボードで起動
       └─ 空 / 存在しない     → 空 Board を返し、KanbanService が既定 6 列をシード
```

ID・`version`・`updatedAt`・カード ID はそのまま保つので、JSON 運用からの移行でも
`expectedVersion`（F9）の連続性が壊れない。検証: `JpaLegacyImportTest`（2 ケース）。

---

## 3. テーブル構成

`ddl-auto: update`（`h2` プロファイル）。開発用ファイル DB 前提のためマイグレーションツールは入れない。
外部キーは張らない — 集計まるごと読み書きするモデルで、永続化単位を明示するため意図的な判断。

### 3.1 `kanban_board`（1 行 = 単一ボード前提）

| 列 | 型 | 備考 |
|---|---|---|
| `id` | `UUID` PK | 安定 ID。再生成しない |
| `name` | `varchar(100)` | |
| `version` | `bigint` | F9 の `expectedVersion` が照合する値そのもの |
| `updated_at` | `timestamp(9)` | `Instant` をそのまま保持 |

JPA の `@Version` は使わない。競合検知是集計側 `Board#assertVersion` が担い、
アプリ側が `ReentrantReadWriteLock` で書込みを直列化している（設計 7.）ため、二重管理は混乱のもとになる。

### 3.2 `kanban_column`

| 列 | 型 | 備考 |
|---|---|---|
| `id` | `UUID` PK | |
| `board_id` | `UUID` not null | 素の列（`@ManyToOne` を使わない） |
| `title` | `varchar(100)` | 列名重複は domain 側で弾く |
| `wip_limit` | `int` | `0` = 無制限 |
| `sort_order` | `int` | 設計 4.2 の添字モデルの RDB 版 |

インデックス: `ix_kanban_column_board (board_id, sort_order)`

### 3.3 `kanban_card`

| 列 | 型 | 備考 |
|---|---|---|
| `id` | `UUID` PK | |
| `column_id` | `UUID` not null | 所属列。移動は UPDATE 1 件で済む |
| `title` | `varchar(200)` | |
| `description` | `varchar(4000)` | nullable |
| `priority` | `varchar(10)` | `@Enumerated(STRING)`。domain の `Priority` を直接使用 |
| `assignee` | `varchar(100)` | nullable |
| `due_date` | `date` | `LocalDate` |
| `created_at` / `updated_at` | `timestamp(9)` | |
| `sort_order` | `int` | 列内の並び順 |

インデックス: `ix_kanban_card_column (column_id, sort_order)`

### 3.4 `kanban_card_label`（`@ElementCollection`）

| 列 | 型 | 備考 |
|---|---|---|
| `card_id` | `UUID` | 所有側の外部キー（`@JoinTable` 相当） |
| `label_index` | `int` | `@OrderColumn`。ラベルの登録順を保つ |
| `label` | `varchar(50)` | domain 側で正規化済み（trim + 小文字化） |

ラベルは部分一致検索に使うことはないので LIKE 最適化はしない。正規化済みのため重複インデックスは不要。
カード行の削除で子テーブル行も同時に消える（`@ElementCollection` は所有側の削除に従う）。検証: `labelRowCount()`。

### 3.5 エンティティ設計の方針

- `@ManyToOne` / `@OneToMany` を使わず、`board_id`・`column_id` を素の UUID 列として持つ。
  集計まるごと読み書きする設計では関係マッピングの利点が薄く、逆に N+1 と cascade の罠が増えるため。
- domain クラス（`Board` / `Column` / `Card`）には JPA 注釈を付けない（設計 3. の層依存ルール）。
  変換は `JpaKanbanRepository#toDomain` / `sync` が行う。

---

## 4. 書き込み: 行単位差分同期

集計まるごと DELETE + INSERT にしない。行単位の利点（書き込み量・監査・将来の外部参照）を保つため、
`id` で付き合わせて **UPDATE / INSERT / DELETE** を出し分ける。

```java
@Transactional(rollbackFor = Exception.class)
public void save(Board board) {
    sync(board);                 // 1) upsert  2) 後片付け  3) flush
}

private void sync(Board board) {
    // 1. board 行を upsert（id で付き合わせ、name / version / updatedAt を更新）
    // 2. 既存 column 行と既存 card 行をまとめて読む（1 + 1 クエリ。N+1 を避ける）
    // 3. syncColumns : 列の title / wipLimit / sort_order を書き、新しい列は INSERT
    // 4. syncCards   : カード全フィールド + sort_order + ラベルを書き、新しいカードは INSERT
    // 5. deleteStale : ドメインに残らなかった行だけを ID 集合で DELETE
    entityManager.flush();
}
```

### 4.1 削除は「upsert の後」「ID 集合で」行う

列削除 + `reassignTo` で移管されたカードは、DB 上は *削除対象の列に属していた* だけだ。
既存実装では `deleteAllByColumnIdIn(removedColumnIds)` で列単位に消していたため、
移管されてまだ生きている行を先に DELETE し、その直後に merge しようとして次を投げた。

```
org.hibernate.ObjectDeletedException: deleted instance passed to merge
```

対策として、削除キーを **列 ID → 行 ID の差分集合** へ変え、必ず upsert の後で消す。

```java
Set<UUID> liveCardIds    = board 上の全カード ID;
List<UUID> staleCardIds  = 既存行 - liveCardIds;   // ここだけ消す
List<UUID> staleColumnIds= 既存列 - liveColumnIds;
cardRows.deleteAllById(staleCardIds);     // ラベル行も従属して消える
columnRows.deleteAllById(staleColumnIds);
```

検証: `JpaKanbanRepositoryTest#columnRemovalCleansRows`（列 3 / カード 1 / ラベル 1 のまま、積み上がらない）。
行の積み上がっていないことは `#syncKeepsRowsInStep` でも確認する（削除 1 件 → `cardRows.count()` が減少、
並び替えは `sort_order` へ書き戻される）。

### 4.2 読み取りは 2 クエリ

```java
columnRows.findByBoardIdOrderBySortOrderAsc(boardId);   // 列を順序付きで
cardRows.findAllForColumns(columnIds);                  // カードを (column_id, sort_order) 順で一括
```

`findAllForColumns` は `order by c.columnId, c.sortOrder`。
`KanbanService` が readLock 内で不可変スナップショット（`BoardDto`）まで作る設計（7.）なので、
この 2 クエリを 1 トランザクションで済ませれば整合性は保てる。

---

## 5. 並行・トランザクション

- 呼び出し側 `KanbanService` が `ReentrantReadWriteLock` で直列化するため、1 回の `save()` = 1 トランザクションで十分。
- `save()` には `@Transactional(rollbackFor = Exception.class)`。途中失敗なら行は Partial に残らない。
- `DataAccessException` は `PersistenceException` へ包んで 500 `INTERNAL` に落とす（設計 5.3）。
  メモリ上の正は失わない（JSON 実装と同じ挙動）。
- H2 file DB の同時アクセスは単一プロセス前提（設計 11 のトレードオフはそのまま）。
- **終了は必ず正常終了で行う**。`Stop-Process -Force`（強制 Kill）は H2 の MVStore ライトバッファ内の
  コミットを失う（検証で実際に再起動後にデータが欠落した）。SIGTERM / Ctrl+C / `POST /actuator/shutdown`
  なら JVM shutdown hook から JPA -> DataSource -> H2 が閉じ、確実にフラッシュされる。

---

## 6. テスト

| クラス | 数 | 検証内容 |
|---|---|---|
| `JpaKanbanRepositoryTest` | 7 | 実装選択、起動シードの行化、全フィールド往返（ラベル・優先度・締切・順序・版数）、差分同期で行が積み上がらない、列削除で行が残らない、版数と `updatedAt` の保持、ボード ID の安定 |
| `JpaLegacyImportTest` | 2 | 空 DB への JSON 取り込み（1 度だけ）・ID/版数の連続性 |
| `JsonModeKeepsDatabaseDisabledTest` | 2 | 既定モードで DataSource / EntityManagerFactory を作らない |

H2 はテストごとにメモリ DB（`jdbc:h2:mem:...`、`ddl-auto: create-drop`）を使い、
`@BeforeEach` で表を空へ戻してから既定 6 列を撮り直す（テスト間依存を消す）。

```
mvn test                       # 110 テスト（既定は JSON。h2 テストはメモリ DB）
mvn test -Dtest='Jpa*Test'     # JPA 実装のみ 9 テスト
```

実 HTTP（jar 起動）でも確認済み:

| 検証 | 結果 |
|---|---|
| `.build/h2-smoke.ps1` | PASS 29 / FAIL 0（CRUD・WIP・`reassignTo`・`VERSION_CONFLICT`・検索・再起動復元・停止後の実 SQL ダンプ） |
| `.build/h2-smoke.ps1` の実 SQL | `kanban_board` 1 行（`version` 保持）/ `kanban_column` 3 行（`sort_order` 0,1,2）/ `kanban_card` 1 行（`URGENT`・`assignee` null＝クリア反映・`sort_order` 0）/ `kanban_card_label` 2 行 |
| `.build/h2-import-smoke.ps1` | PASS 12 / FAIL 0（JSON → H2 自動取り込みで ID・版数・位置・ラベル順が連続） |

---

## 7. 限制と次の一手

| 項目 | 现状 | 必要な対応 |
|---|---|---|
| 複数ボード | `kanban_board` に 1 行前提。複数あっても最小 ID を使い警告ログ | 設計 v2 の複数ボード実装で `board_id` パス追加 |
| JSON への逆移行 | H2 → JSON の書き出しは未実装（移行は JSON → H2 の片道） | `BoardMapper` に変換出口を足す |
| SQLite | 未実装 | `org.xerial:sqlite-jdbc` を追加し、`spring.datasource.url=jdbc:sqlite:kanban.db`、`hibernate.dialect` を指定、`JpaKanbanRepository` を `@ConditionalOnProperty(havingValue="sqlite")` で増やす（`sort_order` 付きスキーマはそのまま流用可） |
| 順序のスケーラビリティ | `sort_order` を移動のたびに書き換える | Fractional Index（`order_key double`）へ移行。`CardRow#sortOrder` を置き換えるだけ |
| コネクションプール | HikariCP（Boot 既定） | H2 file なら既定 10 接続で十分 |

