package app.mizan.identity;

import app.mizan.shared.BusinessRule;
import app.mizan.shared.Permission;
import app.mizan.shared.Role;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Short access tokens and rotating refresh tokens. A refresh token that is used a second time means
 * that somebody has a copy, and ends the whole session. For 30 seconds after its first use it is
 * accepted again: two tabs, or two quick reloads, send the same token without any thief.
 */
@Service
class Sessions {
  static final Duration ACCESS = Duration.ofMinutes(15);
  static final Duration REFRESH = Duration.ofDays(14);
  static final Duration GRACE = Duration.ofSeconds(30);

  record User(
      long id,
      String email,
      String nameEn,
      String nameAr,
      Role role,
      long approvalLimit,
      Set<Permission> permissions) {}

  record Session(String accessToken, long expiresIn, User user, String refreshToken) {}

  private final UserRepository users;
  private final PasswordEncoder passwords;
  private final JwtEncoder tokens;
  private final JdbcClient db;
  private final SecureRandom random = new SecureRandom();

  /** Each Argon2 hash needs 19 MB. Four at a time keep a small server alive under a flood. */
  private final Semaphore hashing = new Semaphore(4);

  private final String decoy;

  Sessions(UserRepository users, PasswordEncoder passwords, JwtEncoder tokens, JdbcClient db) {
    this.users = users;
    this.passwords = passwords;
    this.tokens = tokens;
    this.db = db;
    this.decoy = passwords.encode(UUID.randomUUID().toString());
  }

  @Transactional
  public Session signIn(String email, String password) {
    AppUser user = users.findByEmail(email.strip().toLowerCase()).orElse(null);
    // An unknown address costs the same time as a wrong password, so that nobody can tell them
    // apart.
    boolean right = matches(password, user == null ? decoy : user.passwordHash);
    if (user == null || !right || !user.active) {
      throw BusinessRule.unauthorized(
          "wrong_sign_in", "The email address or the password is wrong.");
    }
    return open(user, UUID.randomUUID(), Instant.now());
  }

  /** Empty means: sign in again. It is not an exception, because the revocation has to be kept. */
  @Transactional
  public Optional<Session> refresh(String token) {
    record Row(
        long id,
        long userId,
        UUID family,
        Timestamp expiresAt,
        Timestamp usedAt,
        Timestamp revokedAt) {}
    Instant now = Instant.now();
    var row =
        db.sql(
                """
                select id, user_id, family, expires_at, used_at, revoked_at
                from refresh_token where token_hash = :hash for update
                """)
            .param("hash", hash(token))
            .query(Row.class)
            .optional()
            .orElse(null);
    if (row == null || row.revokedAt() != null || row.expiresAt().toInstant().isBefore(now)) {
      return Optional.empty();
    }
    if (row.usedAt() == null) {
      db.sql("update refresh_token set used_at = :now where id = :id")
          .param("now", Timestamp.from(now))
          .param("id", row.id())
          .update();
    } else if (row.usedAt().toInstant().plus(GRACE).isBefore(now)) {
      revoke(row.family(), now);
      return Optional.empty();
    }
    return users
        .findById(row.userId())
        .filter(u -> u.active)
        .map(user -> open(user, row.family(), now));
  }

  @Transactional
  public void signOut(String token) {
    db.sql("select family from refresh_token where token_hash = :hash")
        .param("hash", hash(token))
        .query(UUID.class)
        .optional()
        .ifPresent(family -> revoke(family, Instant.now()));
  }

  private Session open(AppUser user, UUID family, Instant now) {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    db.sql("delete from refresh_token where expires_at < :now")
        .param("now", Timestamp.from(now))
        .update();
    db.sql(
            """
            insert into refresh_token (user_id, family, token_hash, expires_at)
            values (:user, :family, :hash, :expires)
            """)
        .param("user", user.id)
        .param("family", family)
        .param("hash", hash(refresh))
        .param("expires", Timestamp.from(now.plus(REFRESH)))
        .update();
    var claims =
        JwtClaimsSet.builder()
            .subject(String.valueOf(user.id))
            .claim("role", user.role.name())
            .issuedAt(now)
            .expiresAt(now.plus(ACCESS))
            .build();
    String access =
        tokens
            .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
    var view =
        new User(
            user.id,
            user.email,
            user.nameEn,
            user.nameAr,
            user.role,
            user.role.approvalLimit(),
            user.role.permissions());
    return new Session(access, ACCESS.toSeconds(), view, refresh);
  }

  private void revoke(UUID family, Instant now) {
    db.sql("update refresh_token set revoked_at = :now where family = :f and revoked_at is null")
        .param("now", Timestamp.from(now))
        .param("f", family)
        .update();
  }

  private boolean matches(String password, String hash) {
    hashing.acquireUninterruptibly();
    try {
      return passwords.matches(password, hash);
    } finally {
      hashing.release();
    }
  }

  private static byte[] hash(String token) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
