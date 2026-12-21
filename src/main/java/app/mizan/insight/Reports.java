package app.mizan.insight;

import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Dates;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The reports of the accountant. All of them add up journal lines; nothing is stored twice. */
@Service
@Transactional(readOnly = true)
public class Reports {
  private final JdbcClient db;
  private final BusinessClock clock;

  Reports(JdbcClient db, BusinessClock clock) {
    this.db = db;
    this.clock = clock;
  }

  /** Balances are positive on the debit side and negative on the credit side. */
  public record TrialRow(
      String code,
      String nameEn,
      String nameAr,
      String type,
      long opening,
      long debit,
      long credit,
      long closing) {}

  public record TrialBalance(
      LocalDate from, LocalDate to, List<TrialRow> rows, long debit, long credit) {}

  public TrialBalance trialBalance(LocalDate from, LocalDate to) {
    LocalDate end = to == null ? clock.today() : to;
    LocalDate start = from == null ? Dates.monthOf(end) : from;
    var rows =
        db.sql(
                """
                select a.code, a.name_en, a.name_ar, a.type,
                  coalesce(sum(l.debit - l.credit) filter (where e.doc_date < :from), 0)::bigint as opening,
                  coalesce(sum(l.debit) filter (where e.doc_date >= :from), 0)::bigint as debit,
                  coalesce(sum(l.credit) filter (where e.doc_date >= :from), 0)::bigint as credit,
                  coalesce(sum(l.debit - l.credit), 0)::bigint as closing
                from account a
                  left join (journal_line l join journal_entry e on e.id = l.entry_id and e.doc_date <= :to)
                    on l.account_code = a.code
                group by a.code having count(l.id) > 0 order by a.code
                """)
            .param("from", start)
            .param("to", end)
            .query(TrialRow.class)
            .list();
    return new TrialBalance(
        start,
        end,
        rows,
        rows.stream().mapToLong(TrialRow::debit).sum(),
        rows.stream().mapToLong(TrialRow::credit).sum());
  }

  /** Income is positive, and so are expenses; the profit is their difference. */
  public record ProfitRow(
      String code, String nameEn, String nameAr, String type, List<Long> amounts, long total) {}

  public record ProfitAndLoss(
      List<LocalDate> months, List<ProfitRow> rows, List<Long> gross, List<Long> profit) {}

  public ProfitAndLoss profitAndLoss(int count) {
    LocalDate current = Dates.monthOf(clock.today());
    LocalDate first =
        db.sql("select min(month) from fiscal_period")
            .query(LocalDate.class)
            .optional()
            .orElse(current);
    List<LocalDate> months = new ArrayList<>();
    for (int i = Math.clamp(count, 1, 24) - 1; i >= 0; i--) {
      LocalDate month = current.minusMonths(i);
      if (!month.isBefore(first)) months.add(month);
    }
    record Cell(
        String code, String nameEn, String nameAr, String type, LocalDate month, long amount) {}
    Map<String, ProfitRow> rows = new LinkedHashMap<>();
    db
        .sql(
            """
            select a.code, a.name_en, a.name_ar, a.type, date_trunc('month', e.doc_date)::date as month,
                   (sum(l.credit - l.debit) * case a.type when 'INCOME' then 1 else -1 end)::bigint as amount
            from journal_line l join journal_entry e on e.id = l.entry_id join account a on a.code = l.account_code
            where a.type in ('INCOME', 'EXPENSE') and e.doc_date >= :from
            group by a.code, 5 order by a.code
            """)
        .param("from", months.getFirst())
        .query(Cell.class)
        .list()
        .stream()
        .forEach(c -> {
          var row =
              rows.computeIfAbsent(
                  c.code(),
                  k ->
                      new ProfitRow(
                          k,
                          c.nameEn(),
                          c.nameAr(),
                          c.type(),
                          new ArrayList<>(java.util.Collections.nCopies(months.size(), 0L)),
                          0));
          int column = months.indexOf(c.month());
          if (column >= 0) row.amounts().set(column, c.amount());
        });
    var list =
        rows.values().stream()
            .map(r ->
                new ProfitRow(
                    r.code(),
                    r.nameEn(),
                    r.nameAr(),
                    r.type(),
                    r.amounts(),
                    r.amounts().stream().mapToLong(Long::longValue).sum()))
            .toList();
    List<Long> gross = new ArrayList<>();
    List<Long> profit = new ArrayList<>();
    for (int m = 0; m < months.size(); m++) {
      long g = 0;
      long p = 0;
      for (var row : list) {
        long signed = row.type().equals("INCOME") ? row.amounts().get(m) : -row.amounts().get(m);
        p += signed;
        if (row.code().startsWith("4") || row.code().startsWith("5")) g += signed;
      }
      gross.add(g);
      profit.add(p);
    }
    return new ProfitAndLoss(months, list, gross, profit);
  }

  public record BalanceRow(String code, String nameEn, String nameAr, long amount) {}

  /**
   * @param earnings the profit since the books started, which belongs to the owner
   */
  public record BalanceSheet(
      LocalDate at,
      List<BalanceRow> assets,
      List<BalanceRow> liabilities,
      List<BalanceRow> equity,
      long earnings,
      long totalAssets,
      long totalLiabilities,
      long totalEquity) {}

  public BalanceSheet balanceSheet(LocalDate wanted) {
    LocalDate at = wanted == null ? clock.today() : wanted;
    record Typed(String code, String nameEn, String nameAr, String type, long amount) {}
    var all =
        db.sql(
                """
                select a.code, a.name_en, a.name_ar, a.type,
                       (sum(l.debit - l.credit) * case when a.type in ('ASSET', 'EXPENSE') then 1 else -1 end)::bigint as amount
                from journal_line l join journal_entry e on e.id = l.entry_id join account a on a.code = l.account_code
                where e.doc_date <= :at group by a.code order by a.code
                """)
            .param("at", at)
            .query(Typed.class)
            .list();
    var byType = new LinkedHashMap<String, List<BalanceRow>>();
    long earnings = 0;
    for (var row : all) {
      if (row.type().equals("INCOME")) earnings += row.amount();
      else if (row.type().equals("EXPENSE")) earnings -= row.amount();
      else if (row.amount() != 0) {
        byType
            .computeIfAbsent(row.type(), t -> new ArrayList<>())
            .add(new BalanceRow(row.code(), row.nameEn(), row.nameAr(), row.amount()));
      }
    }
    var assets = byType.getOrDefault("ASSET", List.of());
    var liabilities = byType.getOrDefault("LIABILITY", List.of());
    var equity = byType.getOrDefault("EQUITY", List.of());
    return new BalanceSheet(
        at,
        assets,
        liabilities,
        equity,
        earnings,
        sum(assets),
        sum(liabilities),
        sum(equity) + earnings);
  }

  private static long sum(List<BalanceRow> rows) {
    return rows.stream().mapToLong(BalanceRow::amount).sum();
  }

  public record OpenDocument(
      String number,
      @Nullable String reference,
      LocalDate date,
      LocalDate dueDate,
      long total,
      long open,
      int daysLate) {}

  public record AgedParty(
      long id,
      String nameEn,
      String nameAr,
      long notDue,
      long upTo30,
      long upTo60,
      long upTo90,
      long older,
      long total,
      List<OpenDocument> documents) {}

  /**
   * @param ledger what the control account says; it has to be the same as the total
   */
  public record Aged(List<AgedParty> parties, long total, long ledger) {}

  public Aged receivables() {
    return aged(
        "select customer_id as party_id, number, null as reference, doc_date, due_date, total, open from invoice where open > 0",
        "select coalesce(sum(l.debit - l.credit), 0)::bigint from journal_line l join account a on a.code = l.account_code where a.role = 'RECEIVABLE'");
  }

  public Aged payables() {
    return aged(
        "select supplier_id as party_id, number, reference, doc_date, due_date, total, open from bill where open > 0",
        "select coalesce(sum(l.credit - l.debit), 0)::bigint from journal_line l join account a on a.code = l.account_code where a.role = 'PAYABLE'");
  }

  private Aged aged(String documents, String balance) {
    record Row(
        long partyId,
        String nameEn,
        String nameAr,
        String number,
        String reference,
        LocalDate date,
        LocalDate dueDate,
        long total,
        long open,
        int daysLate) {}
    Map<Long, List<Row>> byParty = new LinkedHashMap<>();
    db
        .sql(
            """
            select d.party_id, p.name_en, p.name_ar, d.number, d.reference, d.doc_date as date, d.due_date, d.total, d.open,
                   cast(:today as date) - d.due_date as days_late
            from (%s) d join party p on p.id = d.party_id order by p.name_en, d.due_date
            """
                .formatted(documents))
        .param("today", clock.today())
        .query(Row.class)
        .list()
        .stream()
        .forEach(r -> byParty.computeIfAbsent(r.partyId(), k -> new ArrayList<>()).add(r));
    var parties =
        byParty.values().stream()
            .map(rows -> {
              long[] bucket = new long[5];
              for (Row r : rows) {
                int b = r.daysLate() <= 0 ? 0 : Math.min(4, (r.daysLate() - 1) / 30 + 1);
                bucket[b] += r.open();
              }
              Row f = rows.getFirst();
              return new AgedParty(
                  f.partyId(),
                  f.nameEn(),
                  f.nameAr(),
                  bucket[0],
                  bucket[1],
                  bucket[2],
                  bucket[3],
                  bucket[4],
                  rows.stream().mapToLong(Row::open).sum(),
                  rows.stream()
                      .map(r ->
                          new OpenDocument(
                              r.number(),
                              r.reference(),
                              r.date(),
                              r.dueDate(),
                              r.total(),
                              r.open(),
                              Math.max(0, r.daysLate())))
                      .toList());
            })
            .sorted(java.util.Comparator.comparingLong(AgedParty::total).reversed())
            .toList();
    return new Aged(
        parties,
        parties.stream().mapToLong(AgedParty::total).sum(),
        db.sql(balance).query(Long.class).single());
  }

  public record AccountLine(
      LocalDate date,
      String entry,
      @Nullable String source,
      String memo,
      @Nullable String partyEn,
      @Nullable String partyAr,
      long debit,
      long credit,
      long balance) {}

  public record AccountPage(
      String code,
      String nameEn,
      String nameAr,
      String type,
      LocalDate from,
      LocalDate to,
      long opening,
      List<AccountLine> lines,
      long closing) {}

  /** Every movement of one account, down to the document that caused it. */
  public AccountPage account(String code, LocalDate from, LocalDate to) {
    record Account(String nameEn, String nameAr, String type) {}
    var account =
        db.sql("select name_en, name_ar, type from account where code = :c")
            .param("c", code)
            .query(Account.class)
            .optional()
            .orElseThrow(() -> BusinessRule.notFound("account " + code));
    LocalDate end = to == null ? clock.today() : to;
    LocalDate start = from == null ? Dates.monthOf(end) : from;
    long opening =
        db.sql(
                """
                select coalesce(sum(l.debit - l.credit), 0)::bigint from journal_line l
                join journal_entry e on e.id = l.entry_id where l.account_code = :c and e.doc_date < :from
                """)
            .param("c", code)
            .param("from", start)
            .query(Long.class)
            .single();
    var lines =
        db.sql(
                """
                select e.doc_date as date, e.number as entry, e.source, e.memo, p.name_en as party_en, p.name_ar as party_ar,
                       l.debit, l.credit,
                       (:opening + sum(l.debit - l.credit) over (order by e.doc_date, e.id, l.line_no))::bigint as balance
                from journal_line l join journal_entry e on e.id = l.entry_id left join party p on p.id = l.party_id
                where l.account_code = :c and e.doc_date between :from and :to
                order by e.doc_date, e.id, l.line_no limit 2000
                """)
            .param("c", code)
            .param("from", start)
            .param("to", end)
            .param("opening", opening)
            .query(AccountLine.class)
            .list();
    return new AccountPage(
        code,
        account.nameEn(),
        account.nameAr(),
        account.type(),
        start,
        end,
        opening,
        lines,
        lines.isEmpty() ? opening : lines.getLast().balance());
  }

  public record AccountInfo(
      String code, String nameEn, String nameAr, String type, boolean control, long balance) {}

  public List<AccountInfo> accounts() {
    return db.sql(
            """
            select a.code, a.name_en, a.name_ar, a.type, a.control,
                   coalesce((select sum(l.debit - l.credit) from journal_line l where l.account_code = a.code), 0)::bigint as balance
            from account a order by a.code
            """)
        .query(AccountInfo.class)
        .list();
  }
}
