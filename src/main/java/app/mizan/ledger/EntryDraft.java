package app.mizan.ledger;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** An entry on its way to the journal. A line of zero is left out, a negative one changes sides. */
public final class EntryDraft {
  record Line(AccountRole role, long debit, long credit, Long partyId) {}

  final LocalDate date;
  final String memo;
  final List<Line> lines = new ArrayList<>();
  String source;
  Long partyId;

  private EntryDraft(LocalDate date, String memo) {
    this.date = date;
    this.memo = memo;
  }

  public static EntryDraft of(LocalDate date, String memo) {
    return new EntryDraft(date, memo);
  }

  /** The number of the document that this entry comes from. */
  public EntryDraft source(String number) {
    this.source = number;
    return this;
  }

  public EntryDraft party(long id) {
    this.partyId = id;
    return this;
  }

  public EntryDraft debit(AccountRole role, long amount) {
    if (amount > 0) lines.add(new Line(role, amount, 0, partyId));
    if (amount < 0) lines.add(new Line(role, 0, -amount, partyId));
    return this;
  }

  public EntryDraft credit(AccountRole role, long amount) {
    return debit(role, Math.negateExact(amount));
  }
}
