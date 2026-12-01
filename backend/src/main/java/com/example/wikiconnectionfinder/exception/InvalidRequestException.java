package com.example.wikiconnectionfinder.exception;

/** A request validation error whose message is written by the application for the caller. */
public class InvalidRequestException extends IllegalArgumentException {
    public InvalidRequestException(String message) {
        super(message);
    }
}
