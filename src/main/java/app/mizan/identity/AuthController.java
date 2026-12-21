package app.mizan.identity;

import app.mizan.shared.BusinessRule;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The refresh cookie is httpOnly, SameSite=Strict and sent to this path only, so another site can
 * neither read it nor make a browser send it.
 */
@RestController
@RequestMapping("/api/auth")
@Tag(name = "Sign-in")
class AuthController {
  static final String COOKIE = "mizan_refresh";

  record SignIn(
      @NotBlank @Size(max = 200) String email, @NotBlank @Size(max = 200) String password) {}

  record SignedIn(String accessToken, long expiresIn, Sessions.User user) {}

  private final Sessions sessions;
  private final SignInLimiter limiter;
  private final MizanProperties properties;

  AuthController(Sessions sessions, SignInLimiter limiter, MizanProperties properties) {
    this.sessions = sessions;
    this.limiter = limiter;
    this.properties = properties;
  }

  @PostMapping("/sign-in")
  ResponseEntity<SignedIn> signIn(@Valid @RequestBody SignIn command, HttpServletRequest request) {
    String email = command.email().strip().toLowerCase();
    limiter.check(request.getRemoteAddr(), email);
    try {
      return with(sessions.signIn(email, command.password()));
    } catch (BusinessRule wrong) {
      limiter.wrong(request.getRemoteAddr(), email);
      throw wrong;
    }
  }

  @PostMapping("/refresh")
  ResponseEntity<SignedIn> refresh(@CookieValue(name = COOKIE, required = false) String token) {
    return with(
        (token == null ? java.util.Optional.<Sessions.Session>empty() : sessions.refresh(token))
            .orElseThrow(() -> BusinessRule.unauthorized("signed_out", "Please sign in.")));
  }

  @PostMapping("/sign-out")
  ResponseEntity<Void> signOut(@CookieValue(name = COOKIE, required = false) String token) {
    if (token != null) sessions.signOut(token);
    return ResponseEntity.noContent()
        .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO))
        .build();
  }

  private ResponseEntity<SignedIn> with(Sessions.Session session) {
    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, cookie(session.refreshToken(), Sessions.REFRESH))
        .header(HttpHeaders.CACHE_CONTROL, "no-store")
        .body(new SignedIn(session.accessToken(), session.expiresIn(), session.user()));
  }

  private String cookie(String value, Duration age) {
    return ResponseCookie.from(COOKIE, value)
        .httpOnly(true)
        .secure(properties.cookieSecure())
        .sameSite("Strict")
        .path("/api/auth")
        .maxAge(age)
        .build()
        .toString();
  }
}
