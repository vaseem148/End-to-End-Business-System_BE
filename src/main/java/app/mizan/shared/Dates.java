package app.mizan.shared;

import java.time.LocalDate;

public final class Dates {
  private Dates() {}

  /** The date of a document: today unless one is given, and never in the future. */
  public static LocalDate postingDate(LocalDate wanted, BusinessClock clock) {
    LocalDate today = clock.today();
    if (wanted == null) return today;
    if (wanted.isAfter(today)) {
      throw BusinessRule.invalid("date_in_future", "The date cannot be in the future.");
    }
    return wanted;
  }

  /** A document cannot be older than the one that it follows. */
  public static void requireNotBefore(LocalDate date, LocalDate earlier) {
    if (date.isBefore(earlier)) {
      throw BusinessRule.invalid(
              "before_source", "This is before the date of the document it follows.")
          .with("date", earlier);
    }
  }

  public static LocalDate monthOf(LocalDate date) {
    return date.withDayOfMonth(1);
  }
}
