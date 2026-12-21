package app.mizan;

import static org.assertj.core.api.Assertions.assertThat;

import app.mizan.shared.Money;
import app.mizan.stock.MovingAverage;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.constraints.Size;

/** What has to hold for every number, and not only for the ones that somebody thought of. */
class MoneyPropertyTest {
  @Property
  void roundingIsNeverOffByMoreThanHalfAFils(
      @ForAll @LongRange(min = -1_000_000_000_00L, max = 1_000_000_000_00L) long net) {
    long twice = Math.abs(20 * Money.vat(net, 500) - net);
    assertThat(twice).isLessThanOrEqualTo(10);
  }

  @Property
  void aCreditNoteInPartsGivesBackExactlyTheInvoice(
      @ForAll @LongRange(min = 0, max = 1_000_000_00) long amount,
      @ForAll @Size(min = 1, max = 12) List<@IntRange(min = 1, max = 50) Integer> parts) {
    int whole = parts.stream().mapToInt(Integer::intValue).sum();
    long sum = 0;
    int from = 0;
    for (int part : parts) {
      sum += MovingAverage.slice(amount, from, from + part, whole);
      from += part;
    }
    assertThat(sum).isEqualTo(amount);
  }

  @Property
  void stockNeverLosesAFilsAndNeverGoesBelowZero(
      @ForAll @Size(min = 1, max = 40) List<@IntRange(min = -30, max = 30) Integer> moves,
      @ForAll @LongRange(min = 1, max = 9_999_99) long price) {
    int onHand = 0;
    long value = 0;
    long bought = 0;
    long issued = 0;
    for (int qty : moves) {
      if (qty > 0) {
        long paid = Money.times(price + qty * 7L, qty);
        onHand += qty;
        value += paid;
        bought += paid;
      } else {
        int out = Math.min(-qty, onHand);
        long cost = MovingAverage.costOf(out, onHand, value);
        onHand -= out;
        value -= cost;
        issued += cost;
      }
      assertThat(value).isNotNegative();
      assertThat(value == 0 || onHand > 0).as("value without pieces").isTrue();
    }
    assertThat(issued + value).isEqualTo(bought);
  }
}
