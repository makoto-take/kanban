package com.example.kanban.redmine;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Redmine 連携設定（{@code kanban.redmine.*}）。
 *
 * <p><b>既定では未設定（無効）</b>。{@code base-url} と {@code api-key} の両方が揃った時だけ有効になる
 * （{@link #configured()}）。揃っていなければ連携 API は 503 {@code REDMINE_NOT_CONFIGURED} を返し、
 * ボード機能には一切影響しない。
 *
 * <p>連携は <b>片方向（Redmine → ボード）</b>。Redmine 側へ書き戻す処理は存在しない。
 * 取り込みの重複防止はカードの外部参照 {@code CardSource(REDMINE, issueId)} で行う。
 *
 * @param baseUrl              Redmine のベース URL（{@code https://redmine.example.com}）
 * @param apiKey               Redmine の API アクセストークン（{@code X-Redmine-API-Key} ヘッダ）
 * @param projectId            既定のプロジェクト ID または identifier（{@code null} = 全プロジェクト）
 * @param importLabel          取り込みカードに自動で付けるラベル（空文字なら付けない）
 * @param maxIssues            1 回の取り込み・取得で処理する課題数の上限
 * @param perPage              {@code /issues.json} の {@code per_page}
 * @param connectTimeout       接続タイムアウト
 * @param readTimeout          読み取りタイムアウト
 * @param statusColumns        Redmine のステータス名 → 取り込み先列タイトル（未登録なら既定列）
 * @param priorityMapping      Redmine の優先度名 → 本アプリの {@code Priority} 名
 * @param createMissingColumns ステータス映射先の列が無ければ作成する
 * @param updateExisting       既に取り込んだカード（同一課題）の内容を更新する
 * @param issueUrlTemplate     課題 URL のテンプレート（{@code {id}} 展開）。未指定なら {@code {base}/issues/{id}}
 * @param webhookToken         Redmine Webhook 受信時の共有トークン（未設定なら webhook 受信は無効）
 */
@ConfigurationProperties("kanban.redmine")
public record RedmineProperties(
        @DefaultValue("true") boolean enabled,
        String baseUrl,
        String apiKey,
        String projectId,
        @DefaultValue("redmine") String importLabel,
        @DefaultValue("50") int maxIssues,
        @DefaultValue("25") int perPage,
        @DefaultValue("3s") Duration connectTimeout,
        @DefaultValue("10s") Duration readTimeout,
        Map<String, String> statusColumns,
        Map<String, String> priorityMapping,
        @DefaultValue("false") boolean createMissingColumns,
        @DefaultValue("true") boolean updateExisting,
        String issueUrlTemplate,
        String webhookToken) {

    public RedmineProperties {
        baseUrl = trimTrailingSlashes(baseUrl);
        apiKey = trimToNull(apiKey);
        projectId = trimToNull(projectId);
        importLabel = importLabel == null ? "" : importLabel.trim();
        issueUrlTemplate = trimToNull(issueUrlTemplate);
        webhookToken = trimToNull(webhookToken);
        maxIssues = maxIssues <= 0 ? 50 : Math.min(maxIssues, 500);
        perPage = perPage <= 0 ? 25 : Math.min(perPage, 100);
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(3) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(10) : readTimeout;
        statusColumns = normalizeKeys(statusColumns);
        priorityMapping = normalizeKeys(priorityMapping);
    }

    /** 連携が使える状態か（URL と API キーが揃っているか）。 */
    public boolean configured() {
        return enabled && baseUrl != null && apiKey != null;
    }

    /** Redmine Webhook の受信が有効か（トークン設定かつ連携有効）。 */
    public boolean webhookEnabled() {
        return enabled && webhookToken != null;
    }

    /** 課題 URL。{@code {id}} を展開して作る。 */
    public String issueUrl(int issueId) {
        String template = issueUrlTemplate != null
                ? issueUrlTemplate
                : (baseUrl == null ? null : baseUrl + "/issues/{id}");
        return template == null ? null : template.replace("{id}", String.valueOf(issueId));
    }

    /** ステータス名 → 列タイトル。設定された順で大小無視の一致も見る。 */
    public String columnTitleFor(String statusName) {
        return lookup(statusColumns, statusName);
    }

    /** 優先度名 → 本アプリの {@code Priority} 名（見つからなければ {@code null}）。 */
    public String priorityNameFor(String priorityName) {
        return lookup(priorityMapping, priorityName);
    }

    /** API キーはログ・エラーに出さない。表示用はこのメソッドを使う。 */
    public String describe() {
        return configured()
                ? "configured (" + baseUrl + (projectId == null ? "" : ", project=" + projectId) + ")"
                : "not configured";
    }

    /**
     * マップのキーを整える（角括弧除去 + trim + 空除外）。
     *
     * <p>{@code application.yml} では日本語・スペースを含むキーを守るため {@code "[キー]"} 表記が必須だが、
     * 角括弧が値として残った形式（{@code status-columns.[新規]}）にも耐性を持たせる。
     */
    private static Map<String, String> normalizeKeys(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            String key = stripBrackets(entry.getKey());
            String value = trimToNull(entry.getValue());
            if (key != null && value != null) {
                normalized.put(key, value);
            }
        }
        return java.util.Collections.unmodifiableMap(normalized);
    }

    private static String stripBrackets(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.length() >= 2 && trimmed.startsWith("[") && trimmed.endsWith("]")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String lookup(Map<String, String> mapping, String key) {
        if (key == null || key.isBlank() || mapping.isEmpty()) {
            return null;
        }
        String trimmed = key.trim();
        String exact = mapping.get(trimmed);
        if (exact != null) {
            return trimToNull(exact);
        }
        String needle = trimmed.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> entry : mapping.entrySet()) {
            if (entry.getKey().trim().toLowerCase(Locale.ROOT).equals(needle)) {
                return trimToNull(entry.getValue());
            }
        }
        return null;
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String trimTrailingSlashes(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.isEmpty() ? null : trimmed;
    }
}

