package app.mizan.ledger;

import app.mizan.shared.Actor;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Dates;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The journal. Entries are written once and never changed; the database refuses an entry that does
 * not balance, that falls into a closed month, or that moves the inventory account by another
 * amount than the warehouse.
 */
@Service
public class Ledger {
  private final JdbcClient db;
  private final BusinessClock clock;

  Ledger(JdbcClient db, BusinessClock clock) {
    this.db = db;
    this.clock = clock;
  }

  /**
   * Posts the entry of a document inside the transaction of that document.
   *
   * @return the id of the entry, or null if there is nothing to post
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public Long post(EntryDraft draft) {
    if (draft.lines.isEmpty()) return null;
    long id = insertEntry(draft.date, draft.memo, draft.source, null);
    int no = 0;
    for (var line : draft.lines) {
      db.sql(
              """
              insert into journal_line (entry_id, line_no, account_code, debit, credit, party_id)
              select :entry, :no, code, :debit, :credit, :party from account where role = :role
              """)
          .param("entry", id)
          .param("no", ++no)
          .param("debit", line.debit())
          .param("credit", line.credit())
          .param("party", line.partyId())
          .param("role", line.role().name())
          .update();
    }
    return id;
  }

  public record JournalLine(
      @NotBlank String account, @PositiveOrZero long debit, @PositiveOrZero long credit) {}

  public record WriteJournal(
      @Nullable LocalDate date,
      @NotBlank @Size(max = 300) String memo,
      @NotNull @Size(min = 2, max = 60) List<@Valid JournalLine> lines) {}

  /** An entry written by hand, for what has no document of its own: rent, fuel, depreciation. */
  @Transactional
  public String write(WriteJournal command) {
    LocalDate date = Dates.postingDate(command.date(), clock);
    long debit = 0;
    long credit = 0;
    Map<String, Boolean> control = new LinkedHashMap<>();
    db.sql("select code, control from account")
        .query((rs, i) -> control.put(rs.getString(1), rs.getBoolean(2)))
        .list();
    for (var line : command.lines()) {
      Boolean isControl = control.get(line.account());
      if (isControl == null)
        throw BusinessRule.invalid(
            "no_such_account", "There is no account " + line.account() + ".");
      if (isControl) {
        throw BusinessRule.invalid(
                "control_account",
                "Account " + line.account() + " is moved by documents only, not by hand.")
            .with("account", line.account());
      }
      if ((line.debit() == 0) == (line.credit() == 0)) {
        throw BusinessRule.invalid("one_side", "Every line needs an amount on one side.");
      }
      debit = Math.addExact(debit, line.debit());
      credit = Math.addExact(credit, line.credit());
    }
    if (debit != credit) {
      throw BusinessRule.invalid("entry_balanced", "Debit and credit are not equal.")
          .with("debit", debit)
          .with("credit", credit);
    }
    long id = insertEntry(date, command.memo().strip(), null, null);
    int no = 0;
    for (var line : command.lines())
      insertLine(id, ++no, line.account(), line.debit(), line.credit());
    return numberOf(id);
  }

  public record Reverse(@Nullable LocalDate date, @NotBlank @Size(max = 200) String reason) {}

  /** The only way to correct an entry: the same entry with the sides exchanged. */
  @Transactional
  public String reverse(String number, Reverse command) {
    record Old(long id, String source, boolean reversal) {}
    Old old =
        db.sql(
                "select id, source, reverses_id is not null as reversal from journal_entry where number = :n for update")
            .param("n", number)
            .query(Old.class)
            .optional()
            .orElseThrow(() -> BusinessRule.notFound(number));
    if (old.source() != null) {
      throw BusinessRule.conflict(
              "correct_the_document",
              "This entry belongs to " + old.source() + ". Correct the document instead.")
          .with("source", old.source());
    }
    boolean reversed =
        db.sql("select exists (select 1 from journal_entry where reverses_id = :id)")
            .param("id", old.id())
            .query(Boolean.class)
            .single();
    if (reversed || old.reversal()) {
      throw BusinessRule.conflict(
          "already_reversed", "This entry is reversed already, or is a reversal itself.");
    }
    long id =
        insertEntry(
            Dates.postingDate(command.date(), clock), command.reason().strip(), null, old.id());
    db.sql(
            """
            insert into journal_line (entry_id, line_no, account_code, debit, credit, party_id)
            select :new, line_no, account_code, credit, debit, party_id from journal_line where entry_id = :old
            """)
        .param("new", id)
        .param("old", old.id())
        .update();
    return numberOf(id);
  }

  /** All entries that came from one document, as they appear on its posting strip. */
  @Transactional(readOnly = true)
  public List<EntryView> entriesOf(String document) {
    record Row(
        String number,
        LocalDate docDate,
        String memo,
        String code,
        String nameEn,
        String nameAr,
        String type,
        long debit,
        long credit) {}
    List<EntryView> entries = new ArrayList<>();
    db
        .sql(
            """
            select e.number, e.doc_date, e.memo, a.code, a.name_en, a.name_ar, a.type, l.debit, l.credit
            from journal_entry e join journal_line l on l.entry_id = e.id join account a on a.code = l.account_code
            where e.source = :number or e.number = :number
            order by e.id, l.line_no
            """)
        .param("number", document)
        .query(Row.class)
        .list()
        .stream()
        .forEach(r -> {
          if (entries.isEmpty() || !entries.getLast().number().equals(r.number())) {
            entries.add(new EntryView(r.number(), r.docDate(), r.memo(), new ArrayList<>()));
          }
          entries
              .getLast()
              .lines()
              .add(
                  new EntryView.Line(
                      r.code(), r.nameEn(), r.nameAr(), r.type(), r.debit(), r.credit()));
        });
    return entries;
  }

  private long insertEntry(LocalDate date, String memo, String source, Long reverses) {
    ensurePeriods(date);
    return db.sql(
            """
            insert into journal_entry (doc_date, memo, source, reverses_id, created_by, created_at)
            values (:date, :memo, :source, :reverses, :by, :at) returning id
            """)
        .param("date", date)
        .param("memo", memo)
        .param("source", source)
        .param("reverses", reverses)
        .param("by", Actor.current().id())
        .param("at", Timestamp.from(clock.now()))
        .query(Long.class)
        .single();
  }

  /**
   * The months come into being without a gap, from the day the books start to this date. A month in
   * which nothing happened has to be closed too, or it would stay open behind closed ones.
   */
  void ensurePeriods(LocalDate date) {
    db.sql(
            """
            insert into fiscal_period (month)
            select m::date from company c,
              generate_series(date_trunc('month', c.books_start::timestamp), cast(:date as timestamp), interval '1 month') m
            where c.books_start <= cast(:date as date)
              and not exists (select 1 from fiscal_period p where p.month = m::date)
            on conflict do nothing
            """)
        .param("date", date)
        .update();
  }

  private void insertLine(long entry, int no, String account, long debit, long credit) {
    db.sql(
            "insert into journal_line (entry_id, line_no, account_code, debit, credit) values (:e, :n, :a, :d, :c)")
        .param("e", entry)
        .param("n", no)
        .param("a", account)
        .param("d", debit)
        .param("c", credit)
        .update();
  }

  private String numberOf(long id) {
    return db.sql("select number from journal_entry where id = :id")
        .param("id", id)
        .query(String.class)
        .single();
  }
}
