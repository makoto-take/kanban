package com.example.kanban.redmine;

import java.util.List;
import java.util.Optional;

/**
 * Redmine REST API クライアントの抽象（差し替え可能: テストではスタブ、将来は GraphQL 実装など）。
 *
 * <p>呼び出しは常に同期・読み取りのみ。Redmine 側を書き換える操作は持たない。
 */
public interface RedmineClient {

    /** 条件に合う課題を上限まで取得する（更新日の新しい順）。 */
    List<RedmineIssue> fetchIssues(RedmineQuery query);

    /** 単一課題を取得する。存在しなければ空。 */
    Optional<RedmineIssue> fetchIssue(int issueId);

    /** 接続確認を兼ねた総数取得（{@code per_page = 1} で叩く）。 */
    int countIssues(RedmineQuery query);
}
