package com.example.kanban.application.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Redmine 課題の取り込み指示（{@code POST /api/redmine/import}）。
 *
 * <p>{@code issueIds} を指定すればその課題だけ、未指定なら {@code q} / {@code status} / {@code mine}
 * による検索結果を取り込む。取り込みは幂等（同一課題の再取り込みは更新 or スキップ）。
 *
 * @param issueIds             明示選択（Redmine の課題番号）
 * @param q                    キーワード（subject / description / project / tracker / ID の部分一致）
 * @param status               {@code open} / {@code closed} / {@code *} / ステータス ID
 * @param mine                 {@code true} で担当者 = 自分の課題だけ
 * @param limit                取り込み件数上限（{@code kanban.redmine.max-issues} で頭打ち）
 * @param columnTitle          取り込み先列のタイトル（{@code kanban.redmine.status-columns} より優先）
 * @param updateExisting       既に取り込んだ課題の内容を更新するか（未指定なら設定値）
 * @param createMissingColumns 映射先の列が無ければ作成するか（未指定なら設定値）
 * @param expectedVersion      オプティミスティック制御（F9）
 */
public record RedmineImportRequest(
        @Size(max = 200) List<@Min(1) Integer> issueIds,
        @Size(max = 200) String q,
        @Size(max = 40) @Pattern(regexp = "\\d*|open|closed|\\*") String status,
        Boolean mine,
        @Min(1) @Max(500) Integer limit,
        @Size(max = 100) String columnTitle,
        Boolean updateExisting,
        Boolean createMissingColumns,
        Long expectedVersion) {

    /** 検索条件（{@code issueIds} 指定時は使わない）。 */
    public String statusOrDefault() {
        return status == null || status.isBlank() ? "open" : status;
    }
}
