package com.example.kanban.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

import java.net.URI;
import java.util.Map;

/** {@code ProblemDetail} + {@code code} を統一生成するヘルパー（詳細設計 5.3）。 */
final class ProblemDetails {

    static final String PROPERTY_CODE = "code";
    static final String PROPERTY_PROPERTIES = "properties";

    private ProblemDetails() {
    }

    static ProblemDetail of(HttpStatus status, String code, String title, String detail, Object request) {
        return build(status, code, title, detail, requestUri(request), Map.of());
    }

    static ProblemDetail of(HttpStatus status,
                            String code,
                            String title,
                            String detail,
                            Object request,
                            Map<String, Object> properties) {
        return build(status, code, title, detail, requestUri(request), properties);
    }

    private static ProblemDetail build(HttpStatus status,
                                       String code,
                                       String title,
                                       String detail,
                                       String instance,
                                       Map<String, Object> properties) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail == null ? "" : detail);
        // 5.3 の例に合わせて type を常に about:blank（type URI の詳細定義はしない）
        problem.setType(URI.create("about:blank"));
        problem.setTitle(title);
        problem.setInstance(instance == null ? null : URI.create(instance));
        problem.setProperty(PROPERTY_CODE, code);
        if (!properties.isEmpty()) {
            problem.setProperty(PROPERTY_PROPERTIES, properties);
        }
        return problem;
    }

    private static String requestUri(Object request) {
        if (request instanceof jakarta.servlet.http.HttpServletRequest servletRequest) {
            return servletRequest.getRequestURI();
        }
        return null;
    }
}
