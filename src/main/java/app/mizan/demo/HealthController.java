package app.mizan.demo;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Health")
class HealthController {
  /**
   * @param ready false while the demo company is being built; the server answers, but has no data
   */
  record Health(String status, boolean demo, boolean ready, int percent) {}

  private final JdbcClient db;
  private final DemoState state;
  private final DemoProperties properties;

  HealthController(JdbcClient db, DemoState state, DemoProperties properties) {
    this.db = db;
    this.state = state;
    this.properties = properties;
  }

  @GetMapping("/api/health")
  ResponseEntity<Health> health() {
    try {
      db.sql("select 1").query(Integer.class).single();
    } catch (RuntimeException e) {
      return ResponseEntity.status(503)
          .body(new Health("no database", properties.enabled(), false, 0));
    }
    return ResponseEntity.ok(
        new Health("ok", properties.enabled(), state.ready(), state.percent()));
  }
}
