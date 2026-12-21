package app.mizan;

import static app.mizan.shared.Role.ACCOUNTANT;
import static app.mizan.shared.Role.OWNER;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

@ApiTest
class BooksTest {
  @Autowired Api api;
  @Autowired TestCompany company;
  @Autowired JdbcClient db;

  @Test
  void anEntryHasTwoEqualSidesAndIsNeverChangedButReversed() {
    api.post(ACCOUNTANT, "/api/ledger/journals", journal("6200", 100_00, "1110", 99_99))
        .refused(422, "entry_balanced");
    api.post(ACCOUNTANT, "/api/ledger/journals", journal("1300", 100_00, "1110", 100_00))
        .refused(422, "control_account");
    api.post(ACCOUNTANT, "/api/ledger/journals", journal("9999", 100_00, "1110", 100_00))
        .refused(422, "no_such_account");

    long rent = balance("6200");
    String entry =
        api.post(ACCOUNTANT, "/api/ledger/journals", journal("6200", 100_00, "1110", 100_00))
            .number();
    assertThat(balance("6200")).isEqualTo(rent + 100_00);
    var why = Map.of("reason", "Wrong month");
    api.post(ACCOUNTANT, "/api/ledger/journals/" + entry + "/reverse", why).ok();
    assertThat(balance("6200")).isEqualTo(rent);
    api.post(ACCOUNTANT, "/api/ledger/journals/" + entry + "/reverse", why)
        .refused(409, "already_reversed");
  }

  @Test
  void anAccountOfOnesOwnIsInEveryReport() {
    var body = Map.of("code", "6350", "nameEn", "Advertising", "nameAr", "الإعلانات");
    api.post(ACCOUNTANT, "/api/ledger/accounts", body).ok();
    api.post(ACCOUNTANT, "/api/ledger/accounts", body).refused(409, "account_taken");
    for (String code : List.of("7100", "0100", "63500", "abcd")) {
      var wrong = Map.of("code", code, "nameEn", "Wrong", "nameAr", "خطأ");
      api.post(ACCOUNTANT, "/api/ledger/accounts", wrong).refused(422, "invalid");
    }
    api.post(ACCOUNTANT, "/api/ledger/journals", journal("6350", 75_00, "1110", 75_00)).ok();
    for (String report : List.of("trial-balance", "profit-and-loss")) {
      var rows = api.get(ACCOUNTANT, "/api/reports/" + report).ok().body().path("rows");
      assertThat(rows.valueStream().map(r -> r.path("code").asString())).contains("6350");
    }
    var log = api.get(ACCOUNTANT, "/api/audit?entity=account&ref=6350").ok().body().path("entries");
    assertThat(log).hasSize(1);
  }

  /** The first month of the books: salaries, their transfer, the salary file, and the closing. */
  @Test
  void aMonthIsClosedForGood() {
    String month = "/api/ledger/periods/" + company.start + "/close";
    api.post(ACCOUNTANT, "/api/ledger/periods/" + company.start.plusMonths(1) + "/close", "")
        .refused(409, "close_in_order");
    api.post(ACCOUNTANT, "/api/ledger/periods/" + company.today.withDayOfMonth(1) + "/close", "")
        .refused(409, "month_not_over");
    var early = api.post(ACCOUNTANT, month, "").refused(409, "month_not_ready");
    assertThat(early.body().path("values").path("issues").path(0).path("code").asString())
        .isEqualTo("salaries_not_posted");

    // 4,500 a month, two of thirty days unpaid, 250 of overtime.
    var payroll =
        Map.of(
            "month",
            company.start,
            "changes",
            List.of(Map.of("employeeId", company.employee, "additions", 250_00, "unpaidDays", 2)));
    var run = api.post(ACCOUNTANT, "/api/people/payroll", payroll).ok();
    var salaries = run.body().path("entries").path(0).path("lines").path(0);
    assertThat(salaries.path("debit").asLong()).isEqualTo(4_500_00 - 300_00 + 250_00);
    api.post(ACCOUNTANT, "/api/people/payroll", payroll).refused(409, "payroll_done");

    String pay = "/api/people/payroll/" + run.number() + "/pay";
    api.post(ACCOUNTANT, pay, "{}").ok();
    api.post(ACCOUNTANT, pay, "{}").refused(409, "already_paid");
    String file =
        api.get(ACCOUNTANT, "/api/people/payroll/" + run.number() + "/salary-file")
            .ok()
            .body()
            .path("text")
            .asString();
    assertThat(file.split("\r\n")).hasSize(2);
    assertThat(file)
        .startsWith("EDR,00000000000001,")
        .contains(",4200.00,250.00,2")
        .contains("SCR,")
        .contains(",1,4450.00,AED,");

    api.post(ACCOUNTANT, month, "").ok();
    api.post(ACCOUNTANT, month, "").refused(409, "period_closed");
    var late = new java.util.HashMap<String, Object>(journal("6200", 1_00, "1110", 1_00));
    late.put("date", company.start.plusDays(3));
    api.post(ACCOUNTANT, "/api/ledger/journals", late).refused(409, "period_closed");
    late.put("date", company.start.minusDays(1));
    api.post(ACCOUNTANT, "/api/ledger/journals", late).refused(409, "period_missing");
  }

  @Test
  void aVatReturnWaitsForTheEndOfItsQuarterAndForClosedMonths() {
    var today = company.today;
    api.post(ACCOUNTANT, "/api/tax/vat-returns/" + today + "/file", "")
        .refused(409, "quarter_not_over");
    api.post(ACCOUNTANT, "/api/tax/vat-returns/" + today.minusMonths(3) + "/file", "")
        .refused(409, "months_open");
    for (var r : api.get(ACCOUNTANT, "/api/tax/vat-returns").ok().body()) {
      assertThat(r.path("agrees").asBoolean()).isTrue();
      assertThat(r.path("payable").asLong())
          .isEqualTo(r.path("outputVat").asLong() - r.path("inputVat").asLong());
    }
  }

  @Test
  void theReportsAreDifferentViewsOfOneLedger() {
    var trial = api.get(OWNER, "/api/reports/trial-balance?from=" + company.start).ok().body();
    assertThat(trial.path("debit").asLong()).isPositive().isEqualTo(trial.path("credit").asLong());

    var sheet = api.get(OWNER, "/api/reports/balance-sheet").ok().body();
    assertThat(sheet.path("totalAssets").asLong())
        .isEqualTo(sheet.path("totalLiabilities").asLong() + sheet.path("totalEquity").asLong());

    var profit =
        api.get(OWNER, "/api/reports/profit-and-loss?months=12").ok().body().path("profit");
    long total = 0;
    for (var month : profit) total += month.asLong();
    assertThat(total).isEqualTo(sheet.path("earnings").asLong());

    var receivables = api.get(OWNER, "/api/reports/receivables").ok().body();
    assertThat(receivables.path("total").asLong())
        .isEqualTo(receivables.path("ledger").asLong())
        .isEqualTo(balance("1200"));
    var payables = api.get(OWNER, "/api/reports/payables").ok().body();
    assertThat(payables.path("total").asLong()).isEqualTo(payables.path("ledger").asLong());
  }

  @Test
  void theAuditLogKnowsWhoChangedWhat() {
    long supplier = company.supplier();
    var command =
        Map.of(
            "nameEn",
            "New name",
            "nameAr",
            "اسم جديد",
            "emirate",
            "DXB",
            "export",
            false,
            "termsDays",
            45,
            "creditLimit",
            0);
    api.put(ACCOUNTANT, "/api/suppliers/" + supplier, command).ok();
    JsonNode entry =
        api.get(ACCOUNTANT, "/api/audit?entity=party").ok().body().path("entries").path(0);
    assertThat(entry.path("actorEn").asString()).isEqualTo("Test ACCOUNTANT");
    assertThat(entry.toString()).contains("New name").contains("45");
  }

  private long balance(String account) {
    return db.sql(
            "select coalesce(sum(debit - credit), 0)::bigint from journal_line where account_code = :a")
        .param("a", account)
        .query(Long.class)
        .single();
  }

  private static Map<String, Object> journal(String to, long debit, String from, long credit) {
    return Map.of(
        "memo",
        "Test",
        "lines",
        List.of(
            Map.of("account", to, "debit", debit, "credit", 0),
            Map.of("account", from, "debit", 0, "credit", credit)));
  }
}
