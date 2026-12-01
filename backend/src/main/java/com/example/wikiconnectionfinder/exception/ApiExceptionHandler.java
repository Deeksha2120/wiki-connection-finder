package com.example.wikiconnectionfinder.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(Exception.class)
    ProblemDetail apiFailure(Exception exception) {
        return safeProblem(exception);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        if (request instanceof ServletWebRequest servletRequest
                && servletRequest.getResponse() != null && servletRequest.getResponse().isCommitted()) {
            return null;
        }
        if (status.is5xxServerError()) {
            log.error("Request failed: type={}", exception.getClass().getSimpleName());
        }
        return createResponseEntity(ProblemDetail.forStatusAndDetail(status, genericDetail(status)),
                headers, status, request);
    }

    public static ProblemDetail safeProblem(Exception exception) {
        return switch (exception) {
            case InvalidRequestException invalid ->
                    ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, invalid.getMessage());
            case IllegalArgumentException ignored ->
                    ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Check the request and try again.");
            case ArticleNotFoundException ignored ->
                    ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "The Wikipedia article was not found.");
            case WikipediaRateLimitException ignored -> ProblemDetail.forStatusAndDetail(
                    HttpStatus.SERVICE_UNAVAILABLE, "Wikipedia is rate limiting requests; please try again later");
            case WikipediaUpstreamException upstream -> upstream.isTimeout()
                    ? ProblemDetail.forStatusAndDetail(HttpStatus.GATEWAY_TIMEOUT, "Wikipedia request timed out")
                    : ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "Wikipedia request failed");
            case GeminiUpstreamException upstream -> ProblemDetail.forStatusAndDetail(upstream.status(),
                    upstream.status() == HttpStatus.GATEWAY_TIMEOUT
                            ? "Gemini request timed out. Please try again."
                            : "Gemini is temporarily unavailable. Please try again.");
            case TaskRejectedException ignored -> ProblemDetail.forStatusAndDetail(
                    HttpStatus.SERVICE_UNAVAILABLE, "The service is busy. Please try again shortly.");
            default -> {
                log.error("Request failed: type={}", exception.getClass().getSimpleName());
                yield ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                        genericDetail(HttpStatus.INTERNAL_SERVER_ERROR));
            }
        };
    }

    private static String genericDetail(HttpStatusCode status) {
        return status.is4xxClientError() ? "Check the request and try again."
                : "The service could not complete the request. Please try again.";
    }
}
