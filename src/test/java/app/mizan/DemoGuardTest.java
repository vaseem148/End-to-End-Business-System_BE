package app.mizan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.simple.JdbcClient;

@ApiTest
class DemoGuardTest {
  @Autowired JdbcClient db;

  /** Building the demo starts with an empty database. That must never happen to a real company. */
  @Test
  void aCompanyWithRealPeopleIsNeverReplacedByTheDemo() {
    assertThatThrownBy(() ->
            new SpringApplicationBuilder(MizanApplication.class)
                .initializers(new TestDatabase())
                .run(
                    "--mizan.demo.rebuild=true",
                    "--server.port=0",
                    "--spring.datasource.hikari.maximum-pool-size=2")
                .close())
        .hasMessage(
            "This database belongs to a company that is not the demo. It is left as it is.");
    assertThat(db.sql("select count(*) from app_user").query(Integer.class).single()).isEqualTo(5);
  }
}
