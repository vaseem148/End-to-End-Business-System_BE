package app.mizan.ledger;

import app.mizan.shared.Actor;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Dates;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Periods {
  private final JdbcClient db;
  private final BusinessClock clock;
  private final List<ClosingCheck> checks;

  Periods(JdbcClient db, BusinessClock clock, List<ClosingCheck> checks) {
    this.db = db;
    this.clock = clock;
    this.checks = checks;
  }

  public record Period(
      LocalDate month,
      @Nullable Instant closedAt,
      @Nullable String closedByEn,
      @Nullable String closedByAr,
      long entries,
      boolean canClose,
      List<ClosingCheck.Issue> issues) {}

  @Transactional(readOnly = true)
  public List<Period> all() {
    record Row(LocalDate month, Timestamp closedAt, String nameEn, String nameAr, long entries) {}
    var rows =
        db.sql(
                """
                select p.month, p.closed_at, u.name_en, u.name_ar,
                       (select count(*) from journal_entry e where e.doc_date >= p.month and e.doc_date < p.month + interval '1 month') as entries
                from fiscal_period p left join app_user u on u.id = p.closed_by order by p.month
                """)
            .query(Row.class)
            .list();
    LocalDate next =
        rows.stream().filter(r -> r.closedAt() == null).map(Row::month).findFirst().orElse(null);
    LocalDate current = Dates.monthOf(clock.today());
    return rows.stream()
        .map(r -> {
          boolean candidate = r.month().equals(next) && r.month().isBefore(current);
          List<ClosingCheck.Issue> issues = candidate ? issues(r.month()) : List.of();
          return new Period(
              r.month(),
              r.closedAt() == null ? null : r.closedAt().toInstant(),
              r.nameEn(),
              r.nameAr(),
              r.entries(),
              candidate && issues.stream().noneMatch(ClosingCheck.Issue::blocking),
              issues);
        })
        .toList();
  }

  /** Closes the oldest open month for good. Later corrections are reversals in an open month. */
  @Transactional
  public void close(LocalDate month) {
    if (!month.isBefore(Dates.monthOf(clock.today()))) {
      throw BusinessRule.conflict("month_not_over", "This month is not over yet.");
    }
    var open =
        db.sql(
                "select month from fiscal_period where closed_at is null and month <= :m order by month for update")
            .param("m", month)
            .query(LocalDate.class)
            .list();
    if (open.isEmpty() || !open.getLast().equals(month)) {
      throw BusinessRule.conflict("period_closed", "This month is closed already.");
    }
    if (open.size() > 1) {
      throw BusinessRule.conflict("close_in_order", "Close the earlier months first.")
          .with("month", open.getFirst());
    }
    var blocking = issues(month).stream().filter(ClosingCheck.Issue::blocking).toList();
    if (!blocking.isEmpty()) {
      throw BusinessRule.conflict("month_not_ready", "Something in this month is not finished yet.")
          .with("issues", blocking);
    }
    db.sql("update fiscal_period set closed_at = :at, closed_by = :by where month = :m")
        .param("at", Timestamp.from(clock.now()))
        .param("by", Actor.current().id())
        .param("m", month)
        .update();
  }

  private List<ClosingCheck.Issue> issues(LocalDate month) {
    return checks.stream().flatMap(c -> c.openIn(month).stream()).toList();
  }
}
