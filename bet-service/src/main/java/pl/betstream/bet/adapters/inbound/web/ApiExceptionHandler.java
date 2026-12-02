package pl.betstream.bet.adapters.inbound.web;

import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import pl.betstream.bet.domain.OddsNotFoundException;

/**
 * Maps domain errors to problem details. Framework errors such as a malformed path variable are
 * already problem details through {@code spring.mvc.problemdetails.enabled}.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(OddsNotFoundException.class)
    ProblemDetail oddsNotFound(OddsNotFoundException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
        problem.setTitle("Odds not found");
        problem.setProperty("matchId", exception.matchId());
        problem.setInstance(URI.create("/matches/" + exception.matchId() + "/odds"));
        return problem;
    }
}
