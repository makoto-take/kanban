package com.example.kanban.web;

import java.io.IOException;

/** リクエストボディが上限超過（HTTP 413 / code {@code PAYLOAD_TOO_LARGE}、NF4）。 */
public class PayloadTooLargeException extends IOException {

    private static final long serialVersionUID = 1L;

    private final long maxBytes;

    public PayloadTooLargeException(long maxBytes) {
        super("request body exceeds " + maxBytes + " bytes");
        this.maxBytes = maxBytes;
    }

    public long maxBytes() {
        return maxBytes;
    }
}
