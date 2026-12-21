package app.mizan;

import static org.assertj.core.api.Assertions.assertThat;

import app.mizan.shared.Role;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Talks to the server over HTTP, as one of the five people. */
class Api {
  private final HttpClient http = HttpClient.newHttpClient();
  private final Map<Role, String> tokens = new ConcurrentHashMap<>();
  private final Environment environment;
  private final JsonMapper json;

  Api(Environment environment, JsonMapper json) {
    this.environment = environment;
    this.json = json;
  }

  record Answer(int status, JsonNode body, HttpHeaders headers) {
    Answer ok() {
      assertThat(status).as(() -> String.valueOf(body)).isBetween(200, 299);
      return this;
    }

    /** The answer is a problem with this status and code. */
    Answer refused(int status, String code) {
      assertThat(this.status + " " + code())
          .as(() -> String.valueOf(body))
          .isEqualTo(status + " " + code);
      return this;
    }

    String code() {
      return body.path("code").asString("");
    }

    String number() {
      return ok().body.path("number").asString();
    }
  }

  Answer get(Role role, String path) {
    return send(request(path).GET(), role);
  }

  Answer post(Role role, String path, Object body) {
    return send(request(path).POST(json(body)), role);
  }

  Answer put(Role role, String path, Object body) {
    return send(request(path).PUT(json(body)), role);
  }

  Answer send(HttpRequest.Builder request, Role role) {
    if (role != null)
      request.header("Authorization", "Bearer " + tokens.computeIfAbsent(role, this::signIn));
    try {
      var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
      boolean isJson = response.headers().firstValue("content-type").orElse("").contains("json");
      return new Answer(
          response.statusCode(),
          isJson
              ? json.readTree(response.body())
              : json.createObjectNode().put("text", response.body()),
          response.headers());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  HttpRequest.Builder request(String path) {
    String port = environment.getRequiredProperty("local.server.port");
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .header("Content-Type", "application/json");
  }

  HttpRequest.BodyPublisher json(Object body) {
    return HttpRequest.BodyPublishers.ofString(
        body instanceof String text ? text : json.writeValueAsString(body));
  }

  private String signIn(Role role) {
    return post(
            null,
            "/api/auth/sign-in",
            Map.of("email", TestCompany.email(role), "password", TestCompany.PASSWORD))
        .ok()
        .body()
        .path("accessToken")
        .asString();
  }
}
