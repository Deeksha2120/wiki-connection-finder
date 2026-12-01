package com.example.wikiconnectionfinder.exception;

public class WikipediaRateLimitException extends WikipediaUpstreamException {
    public WikipediaRateLimitException() {
        super("Wikipedia is rate limiting requests; please try again later");
    }
}
