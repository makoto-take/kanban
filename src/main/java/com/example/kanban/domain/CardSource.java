package com.example.kanban.domain;

import com.example.kanban.domain.exception.ValidationException;

/**
 * カードの外部システム参照（Redmine 連携など、片方向インポートの重複防止に使う）。
 *
 * <p>{@code (type, id)} の組で一意になる。{@code url} はブラウザからの参照用で任意。
 * domain は Spring・Jackson に依存しないため、JSON 化は {@code CardSourceDto} 側で行う（設計 6.3）。
 */
public record CardSource(String type, String id, String url) {

    public static final String REDMINE = "REDMINE";

    public static final int TYPE_MAX_LENGTH = 20;
    public static final int ID_MAX_LENGTH = 100;
    public static final int URL_MAX_LENGTH = 500;

    public CardSource {
        String normalizedType = normalize(type, "source type");
        String normalizedId = normalize(id, "source id");
        if (normalizedType == null) {
            throw new ValidationException("source type must not be blank");
        }
        if (normalizedId == null) {
            throw new ValidationException("source id must not be blank");
        }
        if (normalizedType.length() > TYPE_MAX_LENGTH) {
            throw new ValidationException("source type must be at most " + TYPE_MAX_LENGTH + " characters");
        }
        if (normalizedId.length() > ID_MAX_LENGTH) {
            throw new ValidationException("source id must be at most " + ID_MAX_LENGTH + " characters");
        }
        if (url != null && url.length() > URL_MAX_LENGTH) {
            throw new ValidationException("source url must be at most " + URL_MAX_LENGTH + " characters");
        }
        // 型は大文字、ID はそのまま（Redmine の課題番号は数字のみだが英数 ID も許容する）。
        type = normalizedType.toUpperCase(java.util.Locale.ROOT);
        id = normalizedId;
        url = blankToNull(url);
    }

    /** Redmine 課題からの参照。{@code issueId} は課題番号（文字列で受け、正規化して保持する）。 */
    public static CardSource redmine(Object issueId, String url) {
        if (issueId == null) {
            throw new ValidationException("redmine issue id must not be null");
        }
        return new CardSource(REDMINE, String.valueOf(issueId), url);
    }

    public boolean isRedmine() {
        return REDMINE.equals(type);
    }

    /** 表示用ラベル（{@code #12345}）。 */
    public String display() {
        return "#" + id;
    }

    private static String normalize(String raw, String field) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String blankToNull(String raw) {
        String trimmed = normalize(raw, "url");
        return trimmed;
    }

    @Override
    public String toString() {
        return type + ":" + id;
    }
}
