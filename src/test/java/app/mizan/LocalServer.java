package app.mizan;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.nio.file.Path;
import org.springframework.boot.SpringApplication;

/**
 * The server for development: with its own PostgreSQL on port 55312, whose data stays in .pgdata,
 * and with the demo company. Start it with {@code ./mvnw spring-boot:test-run}.
 */
public class LocalServer {
  static final int PORT = 55312;

  public static void main(String[] args) throws IOException {
    EmbeddedPostgres.builder()
        .setPort(PORT)
        .setDataDirectory(Path.of(".pgdata"))
        .setCleanDataDirectory(false)
        .setServerConfig("synchronous_commit", "off")
        .setServerConfig("shared_buffers", "64MB")
        .start();
    System.setProperty(
        "spring.datasource.url", "jdbc:postgresql://localhost:" + PORT + "/postgres");
    System.setProperty("spring.datasource.username", "postgres");
    System.setProperty("spring.datasource.password", "postgres");
    var application = new SpringApplication(MizanApplication.class);
    application.setAdditionalProfiles("local");
    application.run(args);
  }
}
