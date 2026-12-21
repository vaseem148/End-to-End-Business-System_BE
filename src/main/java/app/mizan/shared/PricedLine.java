package app.mizan.shared;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.List;
import java.util.function.ToLongFunction;

/** A line with a price and its VAT. */
@MappedSuperclass
public abstract class PricedLine extends DocumentLine {
  public record LineInput(
      @NotNull Long productId,
      @Positive @Max(1_000_000) int qty,
      @PositiveOrZero @Max(Money.MAX_PRICE) long unitPrice) {}

  @Column(updatable = false)
  protected int qty;

  @Column(updatable = false)
  protected long unitPrice;

  @Column(updatable = false)
  protected int vatBp;

  @Column(updatable = false)
  protected long net;

  @Column(updatable = false)
  protected long vat;

  protected PricedLine() {}

  protected PricedLine(int lineNo, long productId, int qty, long unitPrice, int vatBp) {
    super(lineNo, productId);
    this.qty = qty;
    this.unitPrice = unitPrice;
    this.vatBp = vatBp;
    this.net = Money.times(unitPrice, qty);
    this.vat = Money.vat(net, vatBp);
  }

  public int qty() {
    return qty;
  }

  public long unitPrice() {
    return unitPrice;
  }

  public int vatBp() {
    return vatBp;
  }

  public long net() {
    return net;
  }

  public long vat() {
    return vat;
  }

  public static <T> long sum(List<T> lines, ToLongFunction<T> amount) {
    return lines.stream().mapToLong(amount).reduce(0, Math::addExact);
  }
}
