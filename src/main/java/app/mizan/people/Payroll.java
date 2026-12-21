package app.mizan.people;

import app.mizan.ledger.AccountRole;
import app.mizan.ledger.ClosingCheck;
import app.mizan.ledger.EntryDraft;
import app.mizan.ledger.Ledger;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Dates;
import app.mizan.shared.Money;
import app.mizan.shared.Unique;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The monthly salaries: calculated, posted, paid, and written into the file for the bank. */
@Service
public class Payroll implements ClosingCheck {
  /** What is different this month for one person. */
  public record Change(
      @NotNull Long employeeId,
      @PositiveOrZero @Max(Money.MAX_PRICE) long additions,
      @PositiveOrZero @Max(30) int unpaidDays) {}

  public record RunPayroll(
      @NotNull LocalDate month, @NotNull @Size(max = 500) List<@Valid Change> changes) {}

  public record PaySalaries(@Nullable LocalDate date) {}

  public record SalaryFile(String name, String content) {}

  private final EmployeeRepository employees;
  private final PayrollRunRepository runs;
  private final Ledger ledger;
  private final JdbcClient db;
  private final BusinessClock clock;

  Payroll(
      EmployeeRepository employees,
      PayrollRunRepository runs,
      Ledger ledger,
      JdbcClient db,
      BusinessClock clock) {
    this.employees = employees;
    this.runs = runs;
    this.ledger = ledger;
    this.db = db;
    this.clock = clock;
  }

  @Transactional
  public String run(RunPayroll command) {
    Unique.require(command.changes(), Change::employeeId);
    LocalDate month = Dates.monthOf(command.month());
    if (month.isAfter(clock.today())) {
      throw BusinessRule.invalid("date_in_future", "The date cannot be in the future.");
    }
    if (runs.existsByMonth(month)) {
      throw BusinessRule.conflict("payroll_done", "The salaries of this month are posted already.");
    }
    LocalDate lastDay = month.plusMonths(1).minusDays(1);
    LocalDate date = lastDay.isAfter(clock.today()) ? clock.today() : lastDay;
    Map<Long, Change> changes =
        command.changes().stream()
            .collect(Collectors.toMap(Change::employeeId, Function.identity()));
    var run = new PayrollRun(month, date, clock);
    for (Employee e : employees.findAllByOrderByCode()) {
      if (!e.worksIn(month)) continue;
      var change = changes.getOrDefault(e.id, new Change(e.id, 0, 0));
      int missing = Math.min(30, change.unpaidDays() + daysBeforeJoining(e, month));
      long fixed = e.basic + e.housing + e.transport;
      long accrued = e.openingGratuity + runs.gratuityOf(e.id);
      long earned = Gratuity.earned(e.basic, e.joinedOn, lastDay);
      run.add(
          new PayrollRun.Line(
              e,
              change.additions(),
              missing,
              Money.share(fixed, missing, 30),
              Math.max(0, earned - accrued)));
    }
    if (run.lines.isEmpty()) throw BusinessRule.conflict("nobody", "Nobody works in this month.");
    runs.saveAndFlush(run);
    ledger.post(
        EntryDraft.of(date, "Salaries " + month.format(DateTimeFormatter.ofPattern("MM/yyyy")))
            .source(run.number())
            .debit(AccountRole.SALARIES, run.net)
            .debit(AccountRole.GRATUITY_COST, run.gratuity)
            .credit(AccountRole.SALARIES_PAYABLE, run.net)
            .credit(AccountRole.GRATUITY, run.gratuity));
    return run.number();
  }

  @Transactional
  public String pay(String number, PaySalaries command) {
    LocalDate date = Dates.postingDate(command.date(), clock);
    PayrollRun run = runs.findByNumber(number).orElseThrow(() -> BusinessRule.notFound(number));
    if (run.paidOn != null) {
      throw BusinessRule.conflict("already_paid", "These salaries are paid already.");
    }
    Dates.requireNotBefore(date, run.docDate());
    run.paidOn = date;
    ledger.post(
        EntryDraft.of(date, "Salary transfer " + number)
            .source(number)
            .debit(AccountRole.SALARIES_PAYABLE, run.net)
            .credit(AccountRole.BANK, run.net));
    return number;
  }

  /**
   * A salary information file in the layout of the UAE Wage Protection System: one EDR record per
   * person and one SCR record for the employer.
   */
  @Transactional(readOnly = true)
  public SalaryFile salaryFile(String number) {
    record Employer(String employerId, String routingCode) {}
    PayrollRun run = runs.readByNumber(number).orElseThrow(() -> BusinessRule.notFound(number));
    var employer =
        db.sql("select employer_id, routing_code from company").query(Employer.class).single();
    var people =
        employees.findAll().stream().collect(Collectors.toMap(e -> e.id, Function.identity()));
    var now = clock.now().atZone(BusinessClock.UAE);
    LocalDate lastDay = run.month.plusMonths(1).minusDays(1);
    var file = new StringBuilder();
    for (var line : run.lines) {
      Employee e = people.get(line.employeeId);
      file.append(
              String.join(
                  ",",
                  "EDR",
                  e.personId,
                  e.routingCode,
                  e.iban,
                  run.month.toString(),
                  lastDay.toString(),
                  String.valueOf(lastDay.getDayOfMonth()),
                  Money.plain(line.net - line.additions),
                  Money.plain(line.additions),
                  String.valueOf(line.unpaidDays)))
          .append("\r\n");
    }
    file.append(
            String.join(
                ",",
                "SCR",
                employer.employerId(),
                employer.routingCode(),
                now.toLocalDate().toString(),
                now.format(DateTimeFormatter.ofPattern("HHmm")),
                run.month.format(DateTimeFormatter.ofPattern("MMyyyy")),
                String.valueOf(run.lines.size()),
                Money.plain(run.net),
                "AED",
                number))
        .append("\r\n");
    String name =
        employer.employerId() + now.format(DateTimeFormatter.ofPattern("yyMMddHHmmss")) + ".SIF";
    return new SalaryFile(name, file.toString());
  }

  @Override
  @Transactional(readOnly = true)
  public List<Issue> openIn(LocalDate month) {
    return runs.existsByMonth(month)
        ? List.of()
        : List.of(new Issue("salaries_not_posted", List.of(), true));
  }

  private static int daysBeforeJoining(Employee e, LocalDate month) {
    return e.joinedOn.isBefore(month) ? 0 : e.joinedOn.getDayOfMonth() - 1;
  }
}
