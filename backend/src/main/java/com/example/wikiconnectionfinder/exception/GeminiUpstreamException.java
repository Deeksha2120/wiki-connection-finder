package com.example.wikiconnectionfinder.exception;

import org.springframework.http.HttpStatus;

public class GeminiUpstreamException extends RuntimeException {
    private final HttpStatus status;

    public GeminiUpstreamException(String message, HttpStatus status) {
        super(message);
        this.status = status;
    }

    public GeminiUpstreamException(String message, HttpStatus status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
