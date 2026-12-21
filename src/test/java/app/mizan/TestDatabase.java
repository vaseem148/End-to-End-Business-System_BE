package app.mizan;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/**
 * A real PostgreSQL for the tests: the one in TEST_DATABASE_URL, which has to be empty, or one that
 * is unpacked and started on a free port for this run.
 */
class TestDatabase implements ApplicationContextInitializer<ConfigurableApplicationContext> {
  private static Map<String, Object> properties;

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    context
        .getEnvironment()
        .getPropertySources()
        .addFirst(new MapPropertySource("test-database", properties()));
  }

  private static synchronized Map<String, Object> properties() {
    if (properties != null) return properties;
    String url = System.getenv("TEST_DATABASE_URL");
    properties = url == null || url.isBlank() ? embedded() : DatabaseUrl.toProperties(url);
    return properties;
  }

  private static Map<String, Object> embedded() {
    try {
      var postgres =
          EmbeddedPostgres.builder()
              .setServerConfig("fsync", "off")
              .setServerConfig("shared_buffers", "32MB")
              .start();
      return Map.of(
          "spring.datasource.url", postgres.getJdbcUrl("postgres", "postgres"),
          "spring.datasource.username", "postgres",
          "spring.datasource.password", "postgres");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
