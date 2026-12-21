package app.mizan.demo;

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Builds the demo company in the background, so that the server is up while it happens. */
@Component
class DemoRunner implements ApplicationRunner {
  private static final Logger log = LoggerFactory.getLogger(DemoRunner.class);

  private static final String IN_USE =
      "This database belongs to a company that is not the demo. It is left as it is.";

  private final DemoProperties properties;
  private final DemoState state;
  private final DemoCompany company;
  private final ObjectProvider<Flyway> flyway;
  private final JdbcClient db;
  private final ConfigurableApplicationContext context;

  DemoRunner(
      DemoProperties properties,
      DemoState state,
      DemoCompany company,
      ObjectProvider<Flyway> flyway,
      JdbcClient db,
      ConfigurableApplicationContext context) {
    this.properties = properties;
    this.state = state;
    this.company = company;
    this.flyway = flyway;
    this.db = db;
    this.context = context;
  }

  @Override
  public void run(ApplicationArguments arguments) {
    if (properties.rebuild()) {
      if (inUse()) throw new IllegalStateException(IN_USE);
      build();
      System.exit(SpringApplication.exit(context, () -> 0));
    }
    if (!properties.enabled() || complete()) return;
    if (inUse()) {
      log.error(IN_USE);
      return;
    }
    state.at(0);
    Thread.ofPlatform().name("demo").start(this::build);
  }

  private void build() {
    long start = System.nanoTime();
    try {
      state.at(0);
      // The journal refuses to be emptied, and rightly so. Only a new database is empty.
      flyway.getObject().clean();
      flyway.getObject().migrate();
      company.build(state::at);
      db.sql("update company set demo_built_at = now()").update();
      state.at(100);
      log.info("The demo company was built in {} s", (System.nanoTime() - start) / 1_000_000_000);
    } catch (RuntimeException e) {
      log.error("The demo company could not be built", e);
      if (properties.rebuild()) throw e;
    }
  }

  /** Building the demo empties the database, so it must never meet somebody's real books. */
  private boolean inUse() {
    return db.sql("select exists (select 1 from app_user where email not like '%@mizan.demo')")
        .query(Boolean.class)
        .single();
  }

  /** A company without the date was interrupted while it was built, and is started again. */
  private boolean complete() {
    return db.sql("select exists (select 1 from company where demo_built_at is not null)")
        .query(Boolean.class)
        .single();
  }
}
