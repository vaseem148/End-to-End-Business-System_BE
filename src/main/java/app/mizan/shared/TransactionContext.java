package app.mizan.shared;

import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionExecution;
import org.springframework.transaction.TransactionExecutionListener;

/** Tells the database who is acting and when, for the audit log that its triggers write. */
@Component
class TransactionContext implements TransactionExecutionListener {
  private final JdbcClient db;
  private final BusinessClock clock;

  TransactionContext(DataSource dataSource, BusinessClock clock) {
    this.db = JdbcClient.create(dataSource);
    this.clock = clock;
  }

  @Override
  public void afterBegin(TransactionExecution transaction, Throwable failure) {
    Actor actor = Actor.currentOrNull();
    if (failure != null || transaction.isReadOnly() || actor == null) return;
    db.sql("select set_config('mizan.actor', :actor, true), set_config('mizan.now', :now, true)")
        .param("actor", String.valueOf(actor.id()))
        .param("now", clock.now().toString())
        .query()
        .singleRow();
  }
}
