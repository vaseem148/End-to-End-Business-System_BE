package app.mizan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import app.mizan.shared.Role;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Goes around the application with plain SQL. The database has to refuse on its own. */
@ApiTest
class DatabaseGuardTest {
  @Autowired JdbcClient db;
  @Autowired TestCompany company;
  @Autowired Api api;
  @Autowired PlatformTransactionManager transactions;

  @Test
  void anEntryWithUnequalSidesIsNotCommitted() {
    String entry =
        "with e as (insert into journal_entry (doc_date, memo, created_by, created_at)"
            + " values (today_uae(), 'by hand', 1, now()) returning id)"
            + " insert into journal_line (entry_id, line_no, account_code, debit, credit) select id, n, a, d, c from e, ";
    refused(
        "entry_balanced", entry + "(values (1, '6200', 100, 0), (2, '1110', 0, 99)) v(n, a, d, c)");
    refused("entry_balanced", entry + "(values (1, '6200', 100, 0)) v(n, a, d, c)");
    refused("one_side", entry + "(values (1, '6200', 100, 100), (2, '1110', 0, 0)) v(n, a, d, c)");
  }

  @Test
  void historyCannotBeRewritten() {
    company.product(5, 10_00, 20_00);
    for (String table : List.of("journal_entry", "journal_line", "stock_move", "audit_log")) {
      refused("append_only", "delete from " + table);
      refused("append_only", "truncate " + table + " cascade");
    }
    refused("append_only", "update journal_line set debit = debit + 1");
    refused("append_only", "update journal_entry set memo = 'something else'");
    refused("append_only", "update stock_move set qty = qty + 1");
    refused("append_only", "update audit_log set actor_id = 1");
  }

  @Test
  void aLineCannotBeAddedToAnOldEntry() {
    refused(
        "append_only",
        "insert into journal_line (entry_id, line_no, account_code, debit, credit)"
            + " select min(id), 98, '6200', 5, 0 from journal_entry");
  }

  @Test
  void stockCannotGoBelowZeroOrBePromisedTwice() {
    long product = company.product(5, 10_00, 20_00);
    refused(
        "stock_not_negative",
        "update stock_level set on_hand = -1, reserved = 0 where product_id = " + product);
    refused(
        "stock_not_reserved_twice",
        "update stock_level set reserved = 6 where product_id = " + product);
  }

  @Test
  void stockCannotChangeWithoutTheLedger() {
    long product = company.product(5, 10_00, 20_00);
    String move =
        "insert into stock_move (product_id, warehouse_id, kind, source, moved_on, qty, value, entry_id, created_at)"
            + " values (%d, %d, 'COUNT', 'by hand', today_uae(), -1, -1000, %s, now())";
    refused("value_is_posted", move.formatted(product, company.quoz, "null"));
    refused(
        "stock_equals_ledger",
        move.formatted(product, company.quoz, "(select max(id) from journal_entry)"));
  }

  @Test
  void aClosedMonthStaysClosed() {
    // In a transaction of its own that is never committed, so that no other test meets the month.
    new TransactionTemplate(transactions)
        .executeWithoutResult(status -> {
          status.setRollbackOnly();
          var month = company.start.plusMonths(2);
          db.sql("update fiscal_period set closed_at = now(), closed_by = 1 where month = :m")
              .param("m", month)
              .update();
          Throwable e =
              catchThrowable(() ->
                  db.sql(
                          "update fiscal_period set closed_at = null, closed_by = null where month = :m")
                      .param("m", month)
                      .update());
          assertThat(constraint(e)).isEqualTo("period_closed");
        });
    refused("period_closed", "delete from fiscal_period");
    refused("period_closed", "update fiscal_period set month = month + interval '1 year'");
  }

  @Test
  void documentsAreNeverDeletedAndNumbersNeverChosen() {
    long product = company.product(5, 10_00, 20_00);
    var order =
        Map.of(
            "customerId", company.customer(1_000_00),
            "warehouseId", company.quoz,
            "lines", List.of(Map.of("productId", product, "qty", 1, "unitPrice", 20_00)));
    String number = api.post(Role.SALES, "/api/sales/orders", order).number();
    refused("append_only", "delete from sales_order where number = '" + number + "'");
    String given =
        new TransactionTemplate(transactions)
            .execute(status -> {
              status.setRollbackOnly();
              return db.sql(
                      """
                      insert into journal_entry (number, doc_date, memo, created_by, created_at)
                      values ('JE-2000-7777', today_uae(), 'by hand', 1, now()) returning number
                      """)
                  .query(String.class)
                  .single();
            });
    assertThat(given).matches("JE-\\d{4}-\\d{4}").isNotEqualTo("JE-2000-7777");
  }

  private void refused(String rule, String sql) {
    Throwable e = catchThrowable(() -> db.sql(sql).update());
    assertThat(e).as(sql).isNotNull();
    assertThat(constraint(e)).as(e.getMessage()).isEqualTo(rule);
  }

  private static String constraint(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof PSQLException sql) return sql.getServerErrorMessage().getConstraint();
    }
    return "no error from the database: " + e;
  }
}
