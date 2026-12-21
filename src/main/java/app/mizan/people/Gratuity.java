package app.mizan.people;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * End-of-service gratuity as in UAE labour law: 21 days of basic pay for each of the first five
 * years, 30 days for each year after that, and two years of basic pay at most. The law pays it only
 * after one full year. The books provide for it from the first day, because most people stay.
 */
public final class Gratuity {
  private static final long FIVE_YEARS = 5 * 365;

  private Gratuity() {}

  /** What a person with this basic pay has earned by the end of the given day. */
  public static long earned(long monthlyBasic, LocalDate joinedOn, LocalDate day) {
    long served = Math.max(0, ChronoUnit.DAYS.between(joinedOn, day) + 1);
    long weighted = 21 * Math.min(served, FIVE_YEARS) + 30 * Math.max(0, served - FIVE_YEARS);
    long amount =
        BigDecimal.valueOf(monthlyBasic)
            .multiply(BigDecimal.valueOf(weighted))
            .divide(BigDecimal.valueOf(30 * 365), 0, RoundingMode.HALF_UP)
            .longValueExact();
    return Math.min(amount, 24 * monthlyBasic);
  }
}
