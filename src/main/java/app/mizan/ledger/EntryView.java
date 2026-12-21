package app.mizan.ledger;

import java.time.LocalDate;
import java.util.List;

public record EntryView(String number, LocalDate date, String memo, List<Line> lines) {
  public record Line(
      String account, String nameEn, String nameAr, String type, long debit, long credit) {}
}
