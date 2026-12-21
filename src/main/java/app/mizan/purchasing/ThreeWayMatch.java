package app.mizan.purchasing;

import app.mizan.shared.Money;
import java.util.ArrayList;
import java.util.List;

/**
 * Compares what was ordered, what arrived and what the supplier bills. A bill in our favour passes;
 * so does a price that is off by no more than one percent and AED 50 on a line.
 */
public final class ThreeWayMatch {
  static final long TOLERANCE_PERCENT = 1;
  static final long TOLERANCE_FILS = 50_00;

  private ThreeWayMatch() {}

  public enum Reason {
    /** More pieces are billed than have arrived and are not billed yet. */
    QUANTITY,
    /** The price is higher than on the order. */
    PRICE
  }

  public record Input(
      long productId,
      int billed,
      long billedPrice,
      int received,
      int billedBefore,
      long orderedPrice) {}

  /**
   * @param amount what the difference costs, without VAT
   */
  public record Difference(
      long productId,
      Reason reason,
      int expectedQty,
      int billedQty,
      long orderedPrice,
      long billedPrice,
      long amount) {}

  public static List<Difference> compare(List<Input> lines) {
    List<Difference> differences = new ArrayList<>();
    for (Input l : lines) {
      int expected = l.received() - l.billedBefore();
      if (l.billed() > expected) {
        long amount = Money.times(l.billedPrice(), l.billed() - expected);
        differences.add(difference(l, Reason.QUANTITY, expected, amount));
      }
      long extra = Money.times(l.billedPrice() - l.orderedPrice(), l.billed());
      long tolerated =
          Math.min(
              TOLERANCE_FILS, Money.times(l.orderedPrice(), l.billed()) * TOLERANCE_PERCENT / 100);
      if (extra > tolerated) {
        differences.add(difference(l, Reason.PRICE, expected, extra));
      }
    }
    return differences;
  }

  private static Difference difference(Input l, Reason reason, int expected, long amount) {
    return new Difference(
        l.productId(), reason, expected, l.billed(), l.orderedPrice(), l.billedPrice(), amount);
  }
}
