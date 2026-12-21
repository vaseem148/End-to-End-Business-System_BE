package app.mizan.insight;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pairs of numbers that come from different tables and have to be the same. The database already
 * refuses whatever would bring them apart; this shows it.
 */
@Service
public class Checks {
  /**
   * @param unit FILS, PIECES or DOCUMENTS
   */
  public record Check(String code, String unit, long left, long right, boolean level) {}

  private static final String SQL =
      """
      with b as (
        select a.role, coalesce(sum(l.debit - l.credit), 0)::bigint as balance
        from account a left join journal_line l on l.account_code = a.code group by a.role)
      select 1 as n, 'journal' as code, 'FILS' as unit,
             (select coalesce(sum(debit), 0) from journal_line)::bigint as l, (select coalesce(sum(credit), 0) from journal_line)::bigint as r
      union all select 2, 'stock', 'FILS',
             (select coalesce(sum(value), 0) from stock_value)::bigint, (select balance from b where role = 'INVENTORY')
      union all select 3, 'receivables', 'FILS',
             (select coalesce(sum(open), 0) from invoice)::bigint, (select balance from b where role = 'RECEIVABLE')
      union all select 4, 'payables', 'FILS',
             (select coalesce(sum(open), 0) from bill)::bigint, (select -balance from b where role = 'PAYABLE')
      union all select 5, 'not_billed', 'FILS',
             (select coalesce(sum((received - billed) * unit_price), 0) from purchase_order_line)::bigint, (select -balance from b where role = 'GRNI')
      union all select 6, 'gratuity', 'FILS',
             ((select coalesce(sum(opening_gratuity), 0) from employee) + (select coalesce(sum(gratuity), 0) from payroll_run))::bigint,
             (select -balance from b where role = 'GRATUITY')
      union all select 7, 'moves', 'PIECES',
             (select coalesce(sum(qty), 0) from stock_move)::bigint, (select coalesce(sum(on_hand), 0) from stock_level)::bigint
      union all select 8, 'reserved', 'PIECES',
             (select coalesce(sum(reserved), 0) from sales_order_line)::bigint, (select coalesce(sum(reserved), 0) from stock_level)::bigint
      union all select 9, 'numbers', 'DOCUMENTS',
             (select coalesce(sum(last), 0) from number_series)::bigint, (select count(*) from document)
      order by n
      """;

  private final JdbcClient db;

  Checks(JdbcClient db) {
    this.db = db;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public List<Check> all() {
    return db.sql(SQL)
        .query((rs, i) ->
            new Check(
                rs.getString("code"),
                rs.getString("unit"),
                rs.getLong("l"),
                rs.getLong("r"),
                rs.getLong("l") == rs.getLong("r")))
        .list();
  }
}
