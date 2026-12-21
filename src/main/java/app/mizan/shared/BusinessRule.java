package app.mizan.shared;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * Something that the rules of the business do not allow. The code and the values let the web app
 * say it in the language of the reader; the message is the English text for everybody else.
 */
public class BusinessRule extends RuntimeException {
  private final HttpStatus status;
  private final String code;
  private final Map<String, Object> values = new LinkedHashMap<>();

  private BusinessRule(HttpStatus status, String code, String message) {
    super(message);
    this.status = status;
    this.code = code;
  }

  public static BusinessRule conflict(String code, String message) {
    return new BusinessRule(HttpStatus.CONFLICT, code, message);
  }

  public static BusinessRule invalid(String code, String message) {
    return new BusinessRule(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
  }

  public static BusinessRule forbidden(String code, String message) {
    return new BusinessRule(HttpStatus.FORBIDDEN, code, message);
  }

  public static BusinessRule unauthorized(String code, String message) {
    return new BusinessRule(HttpStatus.UNAUTHORIZED, code, message);
  }

  public static BusinessRule tooMany(String code, String message) {
    return new BusinessRule(HttpStatus.TOO_MANY_REQUESTS, code, message);
  }

  public static BusinessRule notFound(String what) {
    return new BusinessRule(HttpStatus.NOT_FOUND, "not_found", "There is no " + what + ".")
        .with("what", what);
  }

  public BusinessRule with(String name, Object value) {
    values.put(name, value);
    return this;
  }

  public HttpStatus status() {
    return status;
  }

  public String code() {
    return code;
  }

  public Map<String, Object> values() {
    return values;
  }
}
