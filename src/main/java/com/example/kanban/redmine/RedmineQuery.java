package com.example.kanban.redmine;

/**
 * 課題取得の絞り込み条件。
 *
 * @param q            キーワード（Redmine の {@code /issues.json} は subject 検索を持たないため、
 *                     取得済み課題に対してクライアント側で部分一致を適用する）
 * @param status       {@code status_id}。{@code open} / {@code closed} / ステータス ID。{@code null} は {@code open}
 * @param assignedToMe {@code true} で {@code assigned_to_id = me}
 * @param limit        取得上限（{@code kanban.redmine.max-issues} で頭打ち）
 */
public record RedmineQuery(String q, String status, boolean assignedToMe, int limit) {

    public static RedmineQuery open(int limit) {
        return new RedmineQuery(null, "open", false, limit);
    }
}
