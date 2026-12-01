package com.example.wikiconnectionfinder.exception;

import org.springframework.http.HttpStatus;

public class GeminiUpstreamException extends RuntimeException {
    private final HttpStatus status;
    private final int upstreamStatus;
    private final String retryAfter;

    public GeminiUpstreamException(String message, HttpStatus status) {
        this(message, status, 0, null);
    }

    public GeminiUpstreamException(String message, HttpStatus status, int upstreamStatus, String retryAfter) {
        super(message);
        this.status = status;
        this.upstreamStatus = upstreamStatus;
        this.retryAfter = retryAfter;
    }

    public HttpStatus status() {
        return status;
    }

    public int upstreamStatus() {
        return upstreamStatus;
    }

    public String retryAfter() {
        return retryAfter;
    }
}
