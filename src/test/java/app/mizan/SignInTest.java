package app.mizan;

import static org.assertj.core.api.Assertions.assertThat;

import app.mizan.shared.Role;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@ApiTest
class SignInTest {
  @Autowired Api api;
  @Autowired JdbcClient db;

  @Test
  void theCookieIsOnlyForTheServer() {
    var answer = signIn(Role.BUYER, TestCompany.PASSWORD).ok();
    String cookie = answer.headers().firstValue("set-cookie").orElseThrow();
    assertThat(cookie).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/auth");
    assertThat(answer.headers().firstValue("cache-control")).contains("no-store");
    assertThat(answer.body().path("user").path("role").asString()).isEqualTo("BUYER");
    assertThat(answer.body().toString()).doesNotContain(tokenOf(answer));
  }

  @Test
  void aWrongPasswordAndAnUnknownAddressLookTheSame() {
    var wrong = signIn(Role.BUYER, "nope").refused(401, "wrong_sign_in");
    var unknown = signIn("nobody@test.example", "nope").refused(401, "wrong_sign_in");
    assertThat(wrong.body().path("detail")).isEqualTo(unknown.body().path("detail"));
  }

  @Test
  void tenWrongPasswordsAreEnough() {
    for (int n = 0; n < 10; n++)
      signIn("guess@test.example", "wrong " + n).refused(401, "wrong_sign_in");
    signIn("guess@test.example", "wrong again").refused(429, "too_many_attempts");
  }

  @Test
  void aRefreshGivesANewCookieEachTime() {
    String first = tokenOf(signIn(Role.SALES, TestCompany.PASSWORD));
    String second = tokenOf(refresh(first).ok());
    assertThat(second).isNotEqualTo(first);
    refresh(second).ok();
  }

  @Test
  void tabsThatRefreshTogetherAllStaySignedIn() throws Exception {
    String token = tokenOf(signIn(Role.SALES, TestCompany.PASSWORD));
    try (var threads = Executors.newFixedThreadPool(6)) {
      Callable<Integer> tab = () -> refresh(token).status();
      for (var answer : threads.invokeAll(List.of(tab, tab, tab, tab, tab, tab))) {
        assertThat(answer.get()).isEqualTo(200);
      }
    }
  }

  @Test
  void aStolenCookieEndsTheSessionForBoth() {
    String stolen = tokenOf(signIn(Role.SALES, TestCompany.PASSWORD));
    String owners = tokenOf(refresh(stolen).ok());
    // The thief comes back after the 30 seconds in which two tabs may share a cookie.
    db.sql(
            "update refresh_token set used_at = used_at - interval '31 seconds' where used_at is not null")
        .update();
    refresh(stolen).refused(401, "signed_out");
    refresh(owners).refused(401, "signed_out");
  }

  @Test
  void signingOutEndsTheSessionOnTheServer() {
    String token = tokenOf(signIn(Role.SALES, TestCompany.PASSWORD));
    assertThat(auth("sign-out", token).status()).isEqualTo(204);
    refresh(token).refused(401, "signed_out");
  }

  @Test
  void onlyHashesAreStored() {
    String token = tokenOf(signIn(Role.SALES, TestCompany.PASSWORD));
    var stored =
        db.sql("select row_to_json(t)::text from refresh_token t").query(String.class).list();
    assertThat(stored).isNotEmpty().noneMatch(row -> row.contains(token));
    var passwords = db.sql("select password_hash from app_user").query(String.class).list();
    assertThat(passwords).allMatch(hash -> hash.contains("$argon2id$"));
  }

  @Test
  void aTokenThatSomebodyChangedIsWorthNothing() {
    String token = signIn(Role.SALES, TestCompany.PASSWORD).body().path("accessToken").asString();
    String[] parts = token.split("\\.");
    String owner =
        new String(java.util.Base64.getUrlDecoder().decode(parts[1])).replace("SALES", "OWNER");
    String forged =
        parts[0]
            + "."
            + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(owner.getBytes())
            + "."
            + parts[2];
    var request =
        api.request("/api/reports/trial-balance").GET().header("Authorization", "Bearer " + forged);
    api.send(request, null).refused(401, "signed_out");
  }

  private Api.Answer signIn(Role role, String password) {
    return signIn(TestCompany.email(role), password);
  }

  private Api.Answer signIn(String email, String password) {
    return api.post(null, "/api/auth/sign-in", Map.of("email", email, "password", password));
  }

  private Api.Answer refresh(String token) {
    return auth("refresh", token);
  }

  private Api.Answer auth(String what, String token) {
    var request = api.request("/api/auth/" + what).header("Cookie", "mizan_refresh=" + token);
    return api.send(request.POST(api.json("")), null);
  }

  private static String tokenOf(Api.Answer answer) {
    return answer
        .headers()
        .firstValue("set-cookie")
        .orElseThrow()
        .replaceAll("^mizan_refresh=([^;]*).*", "$1");
  }
}
