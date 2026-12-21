package app.mizan.tax;

import app.mizan.ledger.AccountRole;
import app.mizan.ledger.EntryDraft;
import app.mizan.ledger.Ledger;
import app.mizan.shared.Actor;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The boxes of the UAE return (form VAT 201) for one calendar quarter. Sales are reported in the
 * emirate of the warehouse that delivered. Imports and the reverse charge do not occur in this
 * company, their boxes stay at zero.
 */
@Service
public class VatReturns {
  public record Box(String code, long amount, long vat) {}

  /**
   * @param agrees whether the documents say the same as the two VAT accounts of the ledger
   */
  public record Return(
      LocalDate start,
      LocalDate end,
      LocalDate dueOn,
      @Nullable String filedAs,
      List<Box> sales,
      List<Box> purchases,
      long outputVat,
      long inputVat,
      long payable,
      long ledgerOutput,
      long ledgerInput,
      boolean agrees,
      boolean monthsClosed,
      boolean canFile) {}

  private final JdbcClient db;
  private final Ledger ledger;
  private final BusinessClock clock;

  VatReturns(JdbcClient db, Ledger ledger, BusinessClock clock) {
    this.db = db;
    this.ledger = ledger;
    this.clock = clock;
  }

  /** The quarters since the books started, the latest first. */
  @Transactional(readOnly = true)
  public List<Return> all() {
    LocalDate start =
        quarterOf(db.sql("select books_start from company").query(LocalDate.class).single());
    List<Return> returns = new java.util.ArrayList<>();
    for (LocalDate q = start; !q.isAfter(clock.today()); q = q.plusMonths(3)) {
      returns.addFirst(of(q));
    }
    return returns;
  }

  @Transactional(readOnly = true)
  public Return of(LocalDate anyDay) {
    LocalDate start = quarterOf(anyDay);
    LocalDate next = start.plusMonths(3);
    List<Box> sales =
        db.sql(
                """
                with t as (
                  select w.emirate, l.vat_bp, l.net, l.vat
                  from invoice i join invoice_line l on l.invoice_id = i.id
                    join warehouse w on w.id = i.warehouse_id
                  where i.doc_date >= :start and i.doc_date < :next
                  union all
                  select w.emirate, il.vat_bp, -l.net, -l.vat
                  from credit_note c join credit_note_line l on l.credit_note_id = c.id
                    join invoice_line il on il.id = l.invoice_line_id
                    join warehouse w on w.id = c.warehouse_id
                  where c.doc_date >= :start and c.doc_date < :next)
                select b.code, cast(coalesce(sum(t.net), 0) as bigint) as amount,
                       cast(coalesce(sum(t.vat), 0) as bigint) as vat
                from (values ('1a', 'AUH', 500), ('1b', 'DXB', 500), ('1c', 'SHJ', 500), ('1d', 'AJM', 500),
                             ('1e', 'UAQ', 500), ('1f', 'RAK', 500), ('1g', 'FUJ', 500), ('4', null, 0))
                       b(code, emirate, bp)
                  left join t on t.vat_bp = b.bp and (b.emirate is null or t.emirate = b.emirate)
                group by b.code order by b.code
                """)
            .param("start", start)
            .param("next", next)
            .query(Box.class)
            .list();
    Box purchases =
        db.sql(
                """
                select '9' as code, cast(coalesce(sum(b.net), 0) as bigint) as amount,
                       cast(coalesce(sum(b.vat), 0) as bigint) as vat
                from bill b join journal_entry e on e.source = b.number
                where e.doc_date >= :start and e.doc_date < :next
                """)
            .param("start", start)
            .param("next", next)
            .query(Box.class)
            .single();
    long output = sales.stream().mapToLong(Box::vat).sum();
    long inLedger = movement(AccountRole.VAT_OUTPUT, start, next);
    long inputInLedger = -movement(AccountRole.VAT_INPUT, start, next);
    String filedAs =
        db.sql("select number from vat_return where period_start = :s")
            .param("s", start)
            .query(String.class)
            .optional()
            .orElse(null);
    boolean agrees = output == inLedger && purchases.vat() == inputInLedger;
    boolean closed =
        db.sql(
                """
                select not exists (
                  select 1 from company c, generate_series(
                      greatest(cast(:start as timestamp), date_trunc('month', c.books_start::timestamp)),
                      cast(:next as timestamp) - interval '1 month', interval '1 month') m
                  where not exists (
                    select 1 from fiscal_period p where p.month = m::date and p.closed_at is not null))
                """)
            .param("start", start)
            .param("next", next)
            .query(Boolean.class)
            .single();
    return new Return(
        start,
        next.minusDays(1),
        next.plusDays(27),
        filedAs,
        sales,
        List.of(purchases),
        output,
        purchases.vat(),
        output - purchases.vat(),
        inLedger,
        inputInLedger,
        agrees,
        closed,
        filedAs == null && agrees && closed && !next.isAfter(clock.today()));
  }

  /**
   * Empties the two VAT accounts of the quarter and pays the difference from the bank. The months
   * have to be closed first, or a late invoice could change a quarter that was reported already.
   */
  @Transactional
  public String file(LocalDate anyDay) {
    Return r = of(anyDay);
    if (r.filedAs() != null) {
      throw BusinessRule.conflict("already_filed", "This return has been filed already.");
    }
    if (!r.end().isBefore(clock.today())) {
      throw BusinessRule.conflict("quarter_not_over", "This quarter is not over yet.");
    }
    if (!r.monthsClosed()) {
      throw BusinessRule.conflict("months_open", "Close the months of this quarter first.");
    }
    if (!r.agrees()) {
      throw BusinessRule.conflict("not_level", "The documents and the ledger do not agree.");
    }
    LocalDate today = clock.today();
    String number =
        db.sql(
                """
                insert into vat_return
                  (doc_date, period_start, period_end, output_vat, input_vat, created_by, created_at)
                values (:date, :start, :end, :output, :input, :by, :at) returning number
                """)
            .param("date", today)
            .param("start", r.start())
            .param("end", r.end())
            .param("output", r.outputVat())
            .param("input", r.inputVat())
            .param("by", Actor.current().id())
            .param("at", Timestamp.from(clock.now()))
            .query(String.class)
            .single();
    ledger.post(
        EntryDraft.of(today, "VAT return " + r.start() + " to " + r.end())
            .source(number)
            .debit(AccountRole.VAT_OUTPUT, r.outputVat())
            .credit(AccountRole.VAT_INPUT, r.inputVat())
            .credit(AccountRole.BANK, r.payable()));
    return number;
  }

  /** What an account gained on its credit side, without the entries of earlier returns. */
  private long movement(AccountRole role, LocalDate start, LocalDate next) {
    return db.sql(
            """
            select cast(coalesce(sum(l.credit - l.debit), 0) as bigint)
            from journal_line l join journal_entry e on e.id = l.entry_id
              join account a on a.code = l.account_code
            where a.role = :role and e.doc_date >= :start and e.doc_date < :next
              and not exists (select 1 from vat_return v where v.number = e.source)
            """)
        .param("role", role.name())
        .param("start", start)
        .param("next", next)
        .query(Long.class)
        .single();
  }

  static LocalDate quarterOf(LocalDate day) {
    return LocalDate.of(day.getYear(), (day.getMonthValue() - 1) / 3 * 3 + 1, 1);
  }
}
