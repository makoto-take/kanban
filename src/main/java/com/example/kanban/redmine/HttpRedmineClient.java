package com.example.kanban.redmine;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Redmine REST API（{@code /issues.json} / {@code /issues/{id}.json}）の実クライアント。
 *
 * <p>認証は {@code X-Redmine-API-Key} ヘッダ。レスポンスは {@link JsonNode} で受け、
 * Redmine のバージョン差（フィールド欠損・null）を吸収して {@link RedmineIssue} 化する。
 * 通信・ステータス・解析の失敗は {@link RedmineUnavailableException}（API キーは漏らさない）。
 */
@Component
public class HttpRedmineClient implements RedmineClient {

    private static final Logger log = LoggerFactory.getLogger(HttpRedmineClient.class);

    static final String API_KEY_HEADER = "X-Redmine-API-Key";

    /** ページング暴走防止（{@code per_page <= 100} なので最大 2000 件まで到達できる）。 */
    private static final int MAX_PAGES = 20;

    private final RedmineProperties properties;
    private final RestClient.Builder restClientBuilder;
    /** レスポンス本文解析用（Boot の Bean に依存しない。Jackson 3 はスレッドセーフ）。 */
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private volatile RestClient restClient;

    public HttpRedmineClient(RedmineProperties properties, RestClient.Builder restClientBuilder) {
        this.properties = properties;
        this.restClientBuilder = restClientBuilder;
    }

    @Override
    public List<RedmineIssue> fetchIssues(RedmineQuery query) {
        RedmineQuery effective = query == null ? RedmineQuery.open(properties.maxIssues()) : query;
        int limit = clampLimit(effective.limit());
        // per_page は全ページで固定に保つ。ページごとに減らすと Redmine の
        // 「page x per_page の窓」がずれて重複・欠落が出るため、最后是丸めて切る。
        int perPage = Math.min(properties.perPage(), limit);
        List<RedmineIssue> collected = new ArrayList<>();

        for (int page = 1; page <= MAX_PAGES; page++) {
            MultiValueMap<String, String> params = baseParams(effective);
            params.add("per_page", String.valueOf(perPage));
            params.add("page", String.valueOf(page));

            JsonNode root = getJson("/issues.json", params);
            int pageCount = 0;
            for (JsonNode issue : root.path("issues")) {
                pageCount++;
                RedmineIssue parsed = RedmineIssue.from(issue);
                if (parsed.matches(effective.q())) {
                    collected.add(parsed);
                    if (collected.size() >= limit) {
                        return List.copyOf(collected);
                    }
                }
            }
            if (pageCount < perPage) {
                break;
            }
            int totalCount = root.path("total_count").asInt(0);
            if (totalCount > 0 && (long) page * perPage >= totalCount) {
                break;
            }
        }
        return List.copyOf(collected);
    }

    @Override
    public Optional<RedmineIssue> fetchIssue(int issueId) {
        if (issueId <= 0) {
            return Optional.empty();
        }
        try {
            JsonNode root = getJson("/issues/" + issueId + ".json", new LinkedMultiValueMap<>());
            JsonNode issue = root.path("issue");
            if (issue.isMissingNode() || issue.isNull()) {
                return Optional.empty();
            }
            return Optional.of(RedmineIssue.from(issue));
        } catch (RedmineUnavailableException ex) {
            if (Integer.valueOf(404).equals(ex.upstreamStatus())) {
                return Optional.empty();
            }
            throw ex;
        }
    }

    @Override
    public int countIssues(RedmineQuery query) {
        MultiValueMap<String, String> params = baseParams(query == null ? RedmineQuery.open(1) : query);
        params.add("per_page", "1");
        params.add("page", "1");
        return getJson("/issues.json", params).path("total_count").asInt(-1);
    }

    // ------------------------------------------------------------------ 内部

    private MultiValueMap<String, String> baseParams(RedmineQuery query) {
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        if (properties.projectId() != null) {
            params.add("project_id", properties.projectId());
        }
        params.add("status_id", query.status() == null || query.status().isBlank()
                ? "open"
                : query.status().trim());
        if (query.assignedToMe()) {
            params.add("assigned_to_id", "me");
        }
        params.add("sort", "updated_on:desc");
        return params;
    }

    private int clampLimit(int limit) {
        return limit <= 0 ? properties.maxIssues() : Math.min(limit, properties.maxIssues());
    }

    private JsonNode getJson(String path, MultiValueMap<String, String> params) {
        if (!properties.configured()) {
            throw new RedmineNotConfiguredException();
        }
        URI uri = UriComponentsBuilder
                .fromUriString(properties.baseUrl() + path)
                .queryParams(params)
                .encode()
                .build()
                .toUri();
        try {
            // 本文を文字列で受け、自前でパースする。リバースプロキシが返す HTML でも
            // 「JSON が不正」と分かる（RestClient の変換例外は消息が固い）。
            String raw = client().get()
                    .uri(uri)
                    .accept(MediaType.APPLICATION_JSON)
                    .header(API_KEY_HEADER, properties.apiKey())
                    .retrieve()
                    .body(String.class);
            if (raw == null || raw.isBlank()) {
                throw new RedmineUnavailableException("redmine returned an empty body for " + path);
            }
            JsonNode body = jsonMapper.readTree(raw);
            if (body == null || body.isNull()) {
                throw new RedmineUnavailableException("redmine returned an empty body for " + path);
            }
            return body;
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            log.warn("redmine returned HTTP {} for {} (response body suppressed)", status, path);
            throw new RedmineUnavailableException("redmine returned HTTP " + status + " for " + path, status, ex);
        } catch (JacksonException ex) {
            throw new RedmineUnavailableException("redmine response was not valid JSON for " + path, ex);
        } catch (RedmineException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new RedmineUnavailableException("redmine request failed for " + path + ": " + ex.getMessage(), ex);
        }
    }

    /** タイムアウト設定付きの {@link RestClient} を遅延生成する（未設定時に起動を失敗させないため）。 */
    private RestClient client() {
        RestClient current = restClient;
        if (current == null) {
            synchronized (this) {
                current = restClient;
                if (current == null) {
                    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
                    factory.setConnectTimeout(properties.connectTimeout());
                    factory.setReadTimeout(properties.readTimeout());
                    current = restClientBuilder.requestFactory(factory).build();
                    restClient = current;
                }
            }
        }
        return current;
    }
}

