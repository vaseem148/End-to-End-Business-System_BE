package app.mizan.stock;

import app.mizan.shared.Money;

/**
 * Stock is kept as pieces and their total value, never as an average price. An issue takes its
 * share of the value, and the last piece takes whatever is left. So no fils is lost to rounding,
 * and the value of the warehouse can equal the inventory account exactly.
 */
public final class MovingAverage {
  private MovingAverage() {}

  /** What {@code qty} pieces cost out of {@code onHand} pieces worth {@code value}. */
  public static long costOf(int qty, int onHand, long value) {
    if (qty < 0 || qty > onHand) throw new IllegalArgumentException(qty + " of " + onHand);
    return qty == 0 ? 0 : Money.share(value, qty, onHand);
  }

  /**
   * The part of an amount that belongs to pieces {@code from} to {@code to} of {@code whole}. Parts
   * that follow each other always add up to the amount.
   */
  public static long slice(long amount, int from, int to, int whole) {
    return Money.share(amount, to, whole) - Money.share(amount, from, whole);
  }
}
