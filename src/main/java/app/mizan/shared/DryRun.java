package app.mizan.shared;

import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a real command, looks at what it did, and rolls everything back. The preview of a posting is
 * therefore the posting itself and not a second implementation that could disagree with it.
 */
@Component
public class DryRun {
  private final TransactionTemplate transaction;
  private final JdbcClient db;

  DryRun(PlatformTransactionManager transactions, JdbcClient db) {
    this.transaction = new TransactionTemplate(transactions);
    this.db = db;
  }

  public <T> T of(Supplier<T> commandAndLook) {
    return transaction.execute(status -> {
      status.setRollbackOnly();
      T result = commandAndLook.get();
      db.sql("set constraints all immediate").update();
      return result;
    });
  }
}
