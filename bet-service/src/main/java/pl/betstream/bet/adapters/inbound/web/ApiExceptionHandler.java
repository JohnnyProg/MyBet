package pl.betstream.bet.adapters.inbound.web;

import com.fasterxml.jackson.databind.JsonMappingException;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.lang.Nullable;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.beans.TypeMismatchException;
import pl.betstream.bet.application.IdempotencyKeyReusedException;
import pl.betstream.bet.application.RateLimitedException;
import pl.betstream.bet.application.RequestInProgressException;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.domain.BetNotFoundException;
import pl.betstream.bet.domain.MatchClosedException;
import pl.betstream.bet.domain.MatchNotFoundException;
import pl.betstream.bet.domain.Odds;
import pl.betstream.bet.domain.OddsChangedException;
import pl.betstream.bet.domain.OddsNotFoundException;

/**
 * Maps errors to RFC 9457 problem details ({@code application/problem+json}). Extends Spring's
 * {@link ResponseEntityExceptionHandler}, so framework errors (unknown path, wrong method, …) stay
 * problem details; request validation errors additionally list the invalid fields in
 * {@code errors: [{field, message}]}, naming headers by their header name.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    static final String RETRY_AFTER_SECONDS = "1";

    // --- 400: request validation ---

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> errors = new ArrayList<>();
        ex.getBindingResult().getFieldErrors().forEach(error -> errors.add(fieldError(error)));
        return invalidRequest(errors);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> errors = new ArrayList<>();
        ex.getParameterValidationResults().forEach(result -> {
            if (result instanceof ParameterErrors parameterErrors) {
                parameterErrors.getFieldErrors().forEach(error -> errors.add(fieldError(error)));
            } else {
                String name = parameterName(result.getMethodParameter());
                for (MessageSourceResolvable error : result.getResolvableErrors()) {
                    errors.add(error(name, error.getDefaultMessage()));
                }
            }
        });
        return invalidRequest(errors);
    }

    @Override
    protected ResponseEntity<Object> handleServletRequestBindingException(ServletRequestBindingException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (ex instanceof MissingRequestHeaderException missing) {
            return invalidRequest(List.of(error(missing.getHeaderName(), "is required")));
        }
        return super.handleServletRequestBindingException(ex, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        if (ex instanceof MethodArgumentTypeMismatchException mismatch) {
            String name = parameterName(mismatch.getParameter());
            String type = mismatch.getRequiredType() == null ? "value" : mismatch.getRequiredType().getSimpleName();
            return invalidRequest(List.of(error(name, "must be a valid " + type)));
        }
        return super.handleTypeMismatch(ex, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (ex.getCause() instanceof JsonMappingException mapping && !mapping.getPath().isEmpty()) {
            String field = mapping.getPath().get(mapping.getPath().size() - 1).getFieldName();
            if (field != null) {
                return invalidRequest(List.of(error(field, "has an invalid value")));
            }
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "the request body is not valid JSON");
        problem.setTitle("Invalid request");
        return ResponseEntity.badRequest().body(problem);
    }

    private static ResponseEntity<Object> invalidRequest(List<Map<String, String>> errors) {
        String fields = String.join(", ", errors.stream().map(e -> e.get("field")).distinct().toList());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "invalid request: " + fields);
        problem.setTitle("Invalid request");
        problem.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(problem);
    }

    private static Map<String, String> fieldError(FieldError error) {
        return error(error.getField(), error.getDefaultMessage());
    }

    private static Map<String, String> error(String field, @Nullable String message) {
        Map<String, String> error = new LinkedHashMap<>();
        error.put("field", field);
        error.put("message", message == null ? "is invalid" : message);
        return error;
    }

    /** Headers by their header name, path variables by their name, others by the parameter name. */
    private static String parameterName(MethodParameter parameter) {
        RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
        if (header != null && !header.name().isEmpty()) {
            return header.name();
        }
        PathVariable path = parameter.getParameterAnnotation(PathVariable.class);
        if (path != null && !path.name().isEmpty()) {
            return path.name();
        }
        return parameter.getParameterName() == null ? "parameter" : parameter.getParameterName();
    }

    // --- 404 ---

    @ExceptionHandler(OddsNotFoundException.class)
    ProblemDetail oddsNotFound(OddsNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
        problem.setTitle("Odds not found");
        problem.setProperty("matchId", exception.matchId());
        problem.setInstance(URI.create("/matches/" + exception.matchId() + "/odds"));
        return problem;
    }

    @ExceptionHandler(MatchNotFoundException.class)
    ProblemDetail matchNotFound(MatchNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
        problem.setTitle("Match not found");
        problem.setProperty("matchId", exception.matchId());
        return problem;
    }

    @ExceptionHandler(BetNotFoundException.class)
    ProblemDetail betNotFound(BetNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
        problem.setTitle("Bet not found");
        problem.setProperty("betId", exception.betId());
        problem.setInstance(URI.create("/bets/" + exception.betId()));
        return problem;
    }

    // --- 409 ---

    @ExceptionHandler(MatchClosedException.class)
    ProblemDetail matchClosed(MatchClosedException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
        problem.setTitle("Match finished");
        problem.setProperty("reason", "MATCH_FINISHED");
        problem.setProperty("matchId", exception.matchId());
        return problem;
    }

    @ExceptionHandler(OddsChangedException.class)
    ProblemDetail oddsChanged(OddsChangedException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
        problem.setTitle("Odds changed");
        problem.setProperty("reason", "ODDS_CHANGED");
        problem.setProperty("matchId", exception.matchId());
        exception.currentOdds().ifPresent(odds -> {
            problem.setProperty("currentOdds", prices(odds));
            problem.setProperty("version", odds.version());
        });
        return problem;
    }

    private static Map<String, BigDecimal> prices(Odds odds) {
        Map<String, BigDecimal> prices = new LinkedHashMap<>();
        prices.put("1", odds.home());
        prices.put("X", odds.draw());
        prices.put("2", odds.away());
        return prices;
    }

    @ExceptionHandler(RequestInProgressException.class)
    ProblemDetail requestInProgress(RequestInProgressException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
        problem.setTitle("Request in progress");
        problem.setProperty("reason", "REQUEST_IN_PROGRESS");
        return problem;
    }

    // --- 422, 429, 503 ---

    @ExceptionHandler(IdempotencyKeyReusedException.class)
    ProblemDetail idempotencyKeyReused(IdempotencyKeyReusedException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY,
                exception.getMessage());
        problem.setTitle("Idempotency key reused");
        return problem;
    }

    @ExceptionHandler(RateLimitedException.class)
    ResponseEntity<ProblemDetail> rateLimited(RateLimitedException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                exception.getMessage());
        problem.setTitle("Too many requests");
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body(problem);
    }

    /**
     * Fail closed (Stage 6, docs/DESIGN_DECISIONS.md): without Redis no bet is accepted and no odds are
     * served; refused fast with {@code Retry-After}, so clients back off and retry.
     */
    @ExceptionHandler(ServiceUnavailableException.class)
    ResponseEntity<ProblemDetail> serviceUnavailable(ServiceUnavailableException exception) {
        logger.warn("Refusing request: " + exception.getMessage(), exception);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                exception.getMessage() + "; retry later");
        problem.setTitle("Service unavailable");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body(problem);
    }

    // --- 500 ---

    /**
     * Anything unexpected (e.g. the database failing while a bet is stored): a problem-details 500
     * without internals; the cause is logged.
     */
    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception exception) {
        logger.error("Unexpected error", exception);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "the request could not be processed; nothing was stored, retry later with the same Idempotency-Key");
        problem.setTitle("Internal error");
        return problem;
    }
}
