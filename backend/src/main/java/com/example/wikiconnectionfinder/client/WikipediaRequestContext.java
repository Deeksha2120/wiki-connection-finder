package com.example.wikiconnectionfinder.client;

import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class WikipediaRequestContext {
    private final BooleanSupplier deadlineExceeded;
    private int totalRequests;
    private int titleResolutionRequests;
    private int cacheHits;
    private int rateLimitResponses;
    private int htmlRequests;
    private int retries;
    private long requestNanos;
    private long htmlFetchNanos;
    private long retryWaitNanos;

    public WikipediaRequestContext(BooleanSupplier deadlineExceeded) {
        this.deadlineExceeded = deadlineExceeded;
    }

    public boolean deadlineExceeded() {
        return deadlineExceeded.getAsBoolean();
    }

    void recordRequest(boolean titleResolution) {
        totalRequests++;
        if (titleResolution) {
            titleResolutionRequests++;
        }
    }

    void recordRateLimitResponse() {
        rateLimitResponses++;
    }

    void recordRequestTime(long nanos) {
        requestNanos += nanos;
    }

    void recordHtmlFetch(long nanos) {
        htmlRequests++;
        htmlFetchNanos += nanos;
    }

    void recordRetry() {
        retries++;
    }

    void recordRetryWait(long nanos) {
        retryWaitNanos += nanos;
    }

    public void recordCacheHits(int count) {
        cacheHits += count;
    }

    public int totalRequests() {
        return totalRequests;
    }

    public int titleResolutionRequests() {
        return titleResolutionRequests;
    }

    public int cacheHits() {
        return cacheHits;
    }

    public int rateLimitResponses() {
        return rateLimitResponses;
    }

    public int htmlRequests() {
        return htmlRequests;
    }

    public int retries() {
        return retries;
    }

    public long requestMillis() {
        return TimeUnit.NANOSECONDS.toMillis(requestNanos);
    }

    public long htmlFetchMillis() {
        return TimeUnit.NANOSECONDS.toMillis(htmlFetchNanos);
    }

    public long retryWaitMillis() {
        return TimeUnit.NANOSECONDS.toMillis(retryWaitNanos);
    }
}
