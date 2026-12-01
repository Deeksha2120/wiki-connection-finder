package com.example.wikiconnectionfinder.exception;

public class WikipediaUpstreamException extends RuntimeException {
    private final boolean timeout;
    private final Long retryDelayMillis;

    public WikipediaUpstreamException(String message, boolean timeout, Long retryDelayMillis) {
        super(message);
        this.timeout = timeout;
        this.retryDelayMillis = retryDelayMillis;
    }

    public WikipediaUpstreamException(String message) {
        this(message, false, null);
    }

    public boolean isTimeout() {
        return timeout;
    }

    public Long retryDelayMillis() {
        return retryDelayMillis;
    }
}
