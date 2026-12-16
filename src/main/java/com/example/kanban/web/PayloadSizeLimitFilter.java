package com.example.kanban.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * リクエストボディ上限（NF4: 既定 1 MB）。
 *
 * <p>Content-Length が既知なら即座に 413 を返す。chunked 等の長さ不明は読み取りを追跡し、
 * 上限超過で {@link PayloadTooLargeException} を送出する（{@code MvcErrorControllerAdvice} が 413 へ変換）。
 * ヘッダ上限は {@code server.max-http-request-header-size}、フォーム／multipart は {@code application.yml} で制限する。
 */
@Component
public class PayloadSizeLimitFilter extends OncePerRequestFilter {

    private final long maxBytes;
    private final JsonMapper jsonMapper;

    public PayloadSizeLimitFilter(@Value("${kanban.max-request-body-size:1MB}") DataSize maxRequestBodySize,
                                  JsonMapper jsonMapper) {
        this.maxBytes = maxRequestBodySize.toBytes();
        this.jsonMapper = jsonMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long declaredLength = request.getContentLengthLong();
        if (declaredLength > maxBytes) {
            reject(request, response, declaredLength);
            return;
        }
        if (declaredLength >= 0L) {
            chain.doFilter(request, response);
            return;
        }
        // chunked 等: 長さ不明。読み取り量を追跡して上限で打ち切る。
        try {
            chain.doFilter(new SizeLimitedRequest(request), response);
        } catch (PayloadTooLargeException ex) {
            reject(request, response, -1L);
        }
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, long declaredLength)
            throws IOException {
        response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
        response.setContentType("application/problem+json;charset=UTF-8");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "about:blank");
        body.put("title", "Payload Too Large");
        body.put("status", HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
        body.put("detail", "request body exceeds " + maxBytes + " bytes");
        body.put("instance", request.getRequestURI());
        body.put("code", RestErrorCodes.PAYLOAD_TOO_LARGE);
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("maxBytes", maxBytes);
        properties.put("declaredLength", declaredLength);
        body.put("properties", properties);
        response.getWriter().write(jsonMapper.writeValueAsString(body));
    }

    private final class SizeLimitedRequest extends HttpServletRequestWrapper {

        private SizeLimitedRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            return new CountingServletInputStream(super.getInputStream());
        }

        @Override
        public BufferedReader getReader() throws IOException {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }

    /** 読み取りバイト数を数え、上限超過で {@link PayloadTooLargeException} を投げる。 */
    private final class CountingServletInputStream extends ServletInputStream {

        private final InputStream delegate;
        private long bytesRead;

        private CountingServletInputStream(InputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public int read() throws IOException {
            int value = delegate.read();
            if (value < 0) {
                return -1;
            }
            check(++bytesRead);
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int count = delegate.read(buffer, offset, length);
            if (count <= 0) {
                return count;
            }
            bytesRead += count;
            check(bytesRead);
            return count;
        }

        @Override
        public boolean isFinished() {
            // available() は「すべて読み終わった」判定には使えない（バッファ残量に基づくため）。
            // 非同期読み取りは本フィルタの対応外（setReadListener が例外を投げる）なので、常に未終了とする。
            return false;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            throw new IllegalStateException("async read is not supported by the size limit filter");
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }

        private void check(long total) throws IOException {
            if (total > maxBytes) {
                throw new PayloadTooLargeException(maxBytes);
            }
        }
    }
}
