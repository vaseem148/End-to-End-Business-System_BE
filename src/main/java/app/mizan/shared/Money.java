package app.mizan.shared;

import java.math.BigDecimal;

/** Money is a whole number of fils in a long. Overflow is an error, never a wrong number. */
public final class Money {
  public static final int STANDARD_VAT_BP = 500;

  /** Ten million dirhams for one piece, ten thousand million for one document. */
  public static final long MAX_PRICE = 10_000_000_00L;

  public static final long MAX_AMOUNT = 10_000_000_000_00L;

  private Money() {}

  public static long times(long unitPrice, int qty) {
    return Math.multiplyExact(unitPrice, (long) qty);
  }

  /** VAT on a net amount, rounded half up to the nearest fils as the tax authority asks. */
  public static long vat(long net, int basisPoints) {
    return share(net, basisPoints, 10_000);
  }

  /** {@code total * part / whole}, rounded half up. The share of the whole is the total itself. */
  public static long share(long total, long part, long whole) {
    if (whole <= 0) throw new IllegalArgumentException("whole must be positive");
    if (total < 0) return -share(-total, part, whole);
    long product = Math.multiplyExact(total, part);
    return Math.floorDiv(Math.addExact(product, whole / 2), whole);
  }

  /** For files and texts that leave the system: 1234567 becomes "12345.67". */
  public static String plain(long fils) {
    return BigDecimal.valueOf(fils, 2).toPlainString();
  }
}
