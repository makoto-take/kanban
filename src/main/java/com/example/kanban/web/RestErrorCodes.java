package com.example.kanban.web;

/** 統一エラーコード（詳細設計 5.3 / F10）。 */
public final class RestErrorCodes {

    public static final String VALIDATION = "VALIDATION";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";
    public static final String UNSUPPORTED_MEDIA_TYPE = "UNSUPPORTED_MEDIA_TYPE";
    public static final String VERSION_CONFLICT = "VERSION_CONFLICT";
    public static final String WIP_LIMIT_EXCEEDED = "WIP_LIMIT_EXCEEDED";
    public static final String DUPLICATE_COLUMN = "DUPLICATE_COLUMN";
    public static final String LAST_COLUMN = "LAST_COLUMN";
    public static final String COLUMN_NOT_EMPTY = "COLUMN_NOT_EMPTY";
    public static final String PAYLOAD_TOO_LARGE = "PAYLOAD_TOO_LARGE";
    public static final String REDMINE_NOT_CONFIGURED = "REDMINE_NOT_CONFIGURED";
    public static final String REDMINE_UNAVAILABLE = "REDMINE_UNAVAILABLE";
    public static final String REDMINE_UNAUTHORIZED = "REDMINE_UNAUTHORIZED";
    public static final String INTERNAL = "INTERNAL";

    private RestErrorCodes() {
    }
}
