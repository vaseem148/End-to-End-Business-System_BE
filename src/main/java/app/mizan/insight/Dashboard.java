package app.mizan.insight;

import app.mizan.shared.Actor;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.Dates;
import app.mizan.shared.Permission;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The first page: money now and in the next weeks, what waits for me, what does not fit. */
@Service
@Transactional(readOnly = true)
public class Dashboard {
  static final int WEEKS = 10;

  /** Money that is expected on a day, and why. */
  public record Expected(
      LocalDate day,
      String kind,
      @Nullable String number,
      @Nullable String nameEn,
      @Nullable String nameAr,
      long amount) {}

  /**
   * @param balance what is in the bank and in the cash box at the end of the week
   */
  public record Week(LocalDate start, long in, long out, long balance, List<Expected> largest) {}

  /**
   * @param lateDays how many days after the due date customers of this company pay on average
   */
  public record Cash(
      long bank, long cash, long lowest, LocalDate lowestWeek, int lateDays, List<Week> weeks) {}

  public record Task(String code, long count, long amount, List<String> documents) {}

  public record Month(LocalDate month, long sales, long cost, long profit) {}

  public record DashboardView(
      LocalDate today,
      @Nullable Cash cash,
      List<Task> waiting,
      List<Task> mismatches,
      List<Month> months,
      List<Checks.Check> checks,
      List<Documents.Row> latest) {}

  private final JdbcClient db;
  private final BusinessClock clock;
  private final Checks checks;
  private final Reports reports;
  private final Catalog catalog;

  Dashboard(JdbcClient db, BusinessClock clock, Checks checks, Reports reports, Catalog catalog) {
    this.db = db;
    this.clock = clock;
    this.checks = checks;
    this.reports = reports;
    this.catalog = catalog;
  }

  public DashboardView view() {
    Actor actor = Actor.current();
    boolean ledger = actor.role().can(Permission.LEDGER_READ);
    var latest =
        db.sql(
                Documents.ROW
                    + " where d.kind in (:kinds) and d.kind <> 'JOURNAL' order by d.created_at desc limit 8")
            .param("kinds", DocumentKind.readableBy(actor.role()))
            .query(Documents.Row.class)
            .list();
    return new DashboardView(
        clock.today(),
        ledger ? cash() : null,
        waiting(actor),
        mismatches(actor),
        ledger ? months() : List.of(),
        ledger ? checks.all() : List.of(),
        latest);
  }

  private Cash cash() {
    LocalDate today = clock.today();
    long bank = balance("BANK");
    long box = balance("CASH");
    int late =
        db.sql(
                """
                select coalesce(round(avg(greatest(r.doc_date - i.due_date, 0))), 0)::int
                from receipt_allocation a join receipt r on r.id = a.receipt_id join invoice i on i.id = a.invoice_id
                """)
            .query(Integer.class)
            .single();
    // An open invoice is expected as late as this customer usually pays. One that is later than
    // that already is expected in a week, not today: hope is not a plan.
    var expected =
        db.sql(
                """
                with habit as (
                  select i.customer_id, round(avg(greatest(r.doc_date - i.due_date, 0)))::int as days
                  from receipt_allocation a join receipt r on r.id = a.receipt_id join invoice i on i.id = a.invoice_id
                  group by i.customer_id),
                vat as (
                  select (date_trunc('quarter', cast(:today as date)) + interval '3 months 27 days')::date as day,
                         coalesce(sum(l.credit - l.debit), 0)::bigint as amount
                  from journal_line l join account a on a.code = l.account_code where a.role in ('VAT_OUTPUT', 'VAT_INPUT'))
                select greatest(i.due_date + coalesce(h.days, 0), cast(:today as date) + 7) as day, 'INVOICE' as kind,
                       i.number, p.name_en, p.name_ar, i.open as amount
                from invoice i join party p on p.id = i.customer_id left join habit h on h.customer_id = i.customer_id
                where i.open > 0
                union all
                select greatest(b.due_date, cast(:today as date)), 'BILL', b.number, p.name_en, p.name_ar, -b.open
                from bill b join party p on p.id = b.supplier_id where b.open > 0
                union all
                select greatest(o.expected_on, cast(:today as date)) + p.terms_days, 'PURCHASE_ORDER', o.number, p.name_en, p.name_ar,
                       -(select sum((l.qty - l.billed) * l.unit_price * 105 / 100) from purchase_order_line l where l.order_id = o.id)::bigint
                from purchase_order o join party p on p.id = o.supplier_id
                where o.status in ('APPROVED', 'PARTLY_RECEIVED', 'RECEIVED')
                  and exists (select 1 from purchase_order_line l where l.order_id = o.id and l.billed < l.qty)
                union all
                select (date_trunc('month', cast(:today as date)) + n * interval '1 month' + interval '1 month 1 day')::date, 'PAYROLL', null, null, null,
                       -(select r.net from payroll_run r order by r.month desc limit 1)
                from generate_series(0, 2) n where exists (select 1 from payroll_run)
                union all
                select r.doc_date, 'PAYROLL', r.number, null, null, -r.net from payroll_run r where r.paid_on is null
                union all
                select day, 'VAT_RETURN', null, null, null, -amount from vat where amount > 0
                order by 1
                """)
            .param("today", today)
            .query(Expected.class)
            .list();
    LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    List<Week> weeks = new ArrayList<>();
    long balance = bank + box;
    for (int w = 0; w < WEEKS; w++) {
      LocalDate start = monday.plusWeeks(w);
      LocalDate next = start.plusWeeks(1);
      boolean first = w == 0;
      var inWeek =
          expected.stream()
              .filter(e -> e.day().isBefore(next) && (first || !e.day().isBefore(start)))
              .toList();
      long in = inWeek.stream().mapToLong(Expected::amount).filter(a -> a > 0).sum();
      long out = inWeek.stream().mapToLong(Expected::amount).filter(a -> a < 0).sum();
      balance += in + out;
      var largest =
          inWeek.stream()
              .sorted((a, b) -> Long.compare(Math.abs(b.amount()), Math.abs(a.amount())))
              .limit(5)
              .toList();
      weeks.add(new Week(start, in, -out, balance, largest));
    }
    Week lowest =
        weeks.stream().min(java.util.Comparator.comparingLong(Week::balance)).orElseThrow();
    return new Cash(bank, box, lowest.balance(), lowest.start(), late, weeks);
  }

  private long balance(String role) {
    return db.sql(
            """
            select coalesce(sum(l.debit - l.credit), 0)::bigint from journal_line l join account a on a.code = l.account_code where a.role = :r
            """)
        .param("r", role)
        .query(Long.class)
        .single();
  }

  /** Only what this person can do something about, most urgent first. */
  private List<Task> waiting(Actor actor) {
    var role = actor.role();
    List<Task> tasks = new ArrayList<>();
    if (role.approvalLimit() > 0) {
      add(
          tasks,
          "approve_purchase",
          "select number, total as amount from purchase_order where status = 'WAITING' and created_by <> :me and total <= :limit",
          actor);
    }
    if (role.can(Permission.INVOICE_WRITE)) {
      add(
          tasks,
          "approve_sales",
          "select number, total as amount from sales_order where status = 'WAITING' and created_by <> :me and total <= :limit",
          actor);
    }
    if (role.can(Permission.STOCK_WRITE)) {
      add(
          tasks,
          "deliver",
          "select number, total as amount from sales_order where status in ('CONFIRMED', 'PARTLY_DELIVERED') order by promised_on",
          actor);
      add(
          tasks,
          "receive",
          "select number, total as amount from purchase_order where status in ('APPROVED', 'PARTLY_RECEIVED') order by expected_on",
          actor);
    }
    if (role.can(Permission.INVOICE_WRITE)) {
      add(
          tasks,
          "invoice",
          "select d.number, (select sum(l.qty * o.unit_price) from delivery_line l join sales_order_line o on o.id = l.order_line_id where l.delivery_id = d.id) as amount from delivery d where not d.invoiced",
          actor);
      add(
          tasks,
          "chase",
          "select number, open as amount from invoice where open > 0 and due_date < :today order by due_date",
          actor);
    }
    if (role.can(Permission.BILL_WRITE)) {
      add(
          tasks,
          "pay",
          "select number, open as amount from bill where open > 0 and due_date <= cast(:today as date) + 7 order by due_date",
          actor);
    }
    if (role.can(Permission.PEOPLE_WRITE)) {
      add(
          tasks,
          "salaries",
          "select number, net as amount from payroll_run where paid_on is null",
          actor);
    }
    if (role.can(Permission.SALES_WRITE)) {
      add(
          tasks,
          "answer",
          "select number, total as amount from quotation where status = 'OPEN' and valid_until >= :today order by valid_until",
          actor);
      add(
          tasks,
          "confirm",
          "select number, total as amount from sales_order where status = 'DRAFT'",
          actor);
    }
    if (role.can(Permission.PURCHASE_WRITE)) {
      var low = catalog.lowStock();
      if (!low.isEmpty()) {
        tasks.add(
            new Task(
                "reorder",
                low.size(),
                low.stream().mapToLong(Catalog.Suggestion::amount).sum(),
                low.stream().limit(3).map(s -> s.product().sku()).toList()));
      }
    }
    return tasks;
  }

  private List<Task> mismatches(Actor actor) {
    List<Task> tasks = new ArrayList<>();
    if (actor.role().can(Permission.PURCHASE_READ)) {
      add(
          tasks,
          "bills_held",
          "select number, total as amount from bill where status = 'HELD' order by doc_date",
          actor);
      add(
          tasks,
          "received_not_billed",
          """
          select o.number, (select sum((l.received - l.billed) * l.unit_price) from purchase_order_line l where l.order_id = o.id) as amount
          from purchase_order o where exists (select 1 from purchase_order_line l where l.order_id = o.id and l.received > l.billed)
            and not exists (select 1 from bill b where b.order_id = o.id and b.status = 'HELD')
            and (select max(g.doc_date) from goods_receipt g where g.order_id = o.id) < cast(:today as date) - 5
          """,
          actor);
      add(
          tasks,
          "arrives_late",
          "select number, total as amount from purchase_order where status in ('APPROVED', 'PARTLY_RECEIVED') and expected_on < :today",
          actor);
    }
    if (actor.role().can(Permission.SALES_READ)) {
      add(
          tasks,
          "delivers_late",
          "select number, total as amount from sales_order where status in ('CONFIRMED', 'PARTLY_DELIVERED') and promised_on < :today",
          actor);
      add(
          tasks,
          "short",
          """
          select o.number, o.total as amount from sales_order o where o.status in ('DRAFT', 'WAITING') and exists (
            select 1 from sales_order_line l left join stock_level s on s.product_id = l.product_id and s.warehouse_id = o.warehouse_id
            where l.order_id = o.id and l.qty > coalesce(s.on_hand - s.reserved, 0))
          """,
          actor);
    }
    return tasks;
  }

  private void add(List<Task> tasks, String code, String sql, Actor actor) {
    var statement =
        db.sql(
            "with t as (%s) select count(*), coalesce(sum(amount), 0)::bigint, array(select number from t limit 3) from t"
                .formatted(sql));
    if (sql.contains(":today")) statement = statement.param("today", clock.today());
    if (sql.contains(":me")) {
      statement = statement.param("me", actor.id()).param("limit", actor.role().approvalLimit());
    }
    Task task =
        statement
            .query((rs, i) ->
                new Task(
                    code,
                    rs.getLong(1),
                    rs.getLong(2),
                    rs.getArray(3) == null
                        ? List.of()
                        : Arrays.asList((String[]) rs.getArray(3).getArray())))
            .single();
    if (task.count() > 0) tasks.add(task);
  }

  private List<Month> months() {
    var report = reports.profitAndLoss(7);
    List<Month> months = new ArrayList<>();
    for (int m = 0; m < report.months().size(); m++) {
      int column = m;
      long sales =
          report.rows().stream()
              .filter(r -> r.code().startsWith("41"))
              .mapToLong(r -> r.amounts().get(column))
              .sum();
      long cost =
          report.rows().stream()
              .filter(r -> r.code().startsWith("5"))
              .mapToLong(r -> r.amounts().get(column))
              .sum();
      months.add(
          new Month(Dates.monthOf(report.months().get(m)), sales, cost, report.profit().get(m)));
    }
    return months;
  }
}
