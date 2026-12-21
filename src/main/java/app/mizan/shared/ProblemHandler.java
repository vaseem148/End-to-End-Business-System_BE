package app.mizan.shared;

import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Every error leaves as an RFC 9457 problem with a stable code, and without a stack trace. */
@RestControllerAdvice
class ProblemHandler extends ResponseEntityExceptionHandler {
  private static final Logger log = LoggerFactory.getLogger(ProblemHandler.class);

  /** The rules that live in the database, as a person would say them. */
  private static final Map<String, String> CONSTRAINTS =
      Map.of(
          "stock_not_negative", "There is not enough of this product in the warehouse.",
          "stock_not_reserved_twice", "These pieces are already promised to another order.",
          "period_closed", "This month is closed. Post the correction in an open month.",
          "period_missing", "The books do not cover this date.",
          "entry_balanced", "Debit and credit are not equal.",
          "bill_entered_once", "This supplier's bill number was entered before.",
          "bill_not_overpaid", "This would pay the bill twice.",
          "not_overpaid", "This is more than what is still open on the invoice.",
          "four_eyes", "Whoever creates an order cannot approve it.",
          "not_billed_before_received", "Goods cannot be billed before they arrive.");

  @ExceptionHandler(BusinessRule.class)
  ProblemDetail businessRule(BusinessRule e) {
    ProblemDetail problem = problem(e.status(), e.code(), e.getMessage());
    if (!e.values().isEmpty()) problem.setProperty("values", e.values());
    return problem;
  }

  @ExceptionHandler({
    DataIntegrityViolationException.class,
    org.hibernate.exception.ConstraintViolationException.class
  })
  ProblemDetail constraint(Exception e) {
    String rule = constraintOf(e);
    String explanation = CONSTRAINTS.get(rule);
    if (explanation != null) return problem(HttpStatus.CONFLICT, rule, explanation);
    log.warn("Unexpected constraint violation: {}", rule);
    return problem(HttpStatus.CONFLICT, "conflict", "This does not fit to what is already stored.");
  }

  /** The name of the constraint, also when one of our triggers raised it. */
  static String constraintOf(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof org.postgresql.util.PSQLException sql
          && sql.getServerErrorMessage() != null) {
        String name = sql.getServerErrorMessage().getConstraint();
        return name == null ? "" : name;
      }
    }
    return "";
  }

  @ExceptionHandler({OptimisticLockingFailureException.class, CannotAcquireLockException.class})
  ProblemDetail stale(Exception e) {
    return problem(
        HttpStatus.CONFLICT,
        "changed_meanwhile",
        "Somebody changed this a moment ago. Load it again and retry.");
  }

  @ExceptionHandler(AccessDeniedException.class)
  ProblemDetail denied(AccessDeniedException e) {
    return problem(HttpStatus.FORBIDDEN, "not_allowed", "Your role cannot do this.");
  }

  @ExceptionHandler(Exception.class)
  ProblemDetail unexpected(Exception e) {
    log.error("Unexpected error", e);
    return problem(
        HttpStatus.INTERNAL_SERVER_ERROR,
        "unexpected",
        "Something went wrong on our side. Try again.");
  }

  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException e,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    ProblemDetail problem =
        problem(HttpStatus.UNPROCESSABLE_CONTENT, "invalid", "Some fields need a correction.");
    Map<String, String> fields = new TreeMap<>();
    for (FieldError error : e.getBindingResult().getFieldErrors()) {
      fields.putIfAbsent(error.getField(), String.valueOf(error.getDefaultMessage()));
    }
    problem.setProperty("fields", fields);
    return ResponseEntity.status(problem.getStatus()).body(problem);
  }

  private static ProblemDetail problem(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setProperty("code", code);
    return problem;
  }
}
