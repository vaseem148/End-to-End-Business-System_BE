package app.mizan.purchasing;

import app.mizan.ledger.AccountRole;
import app.mizan.ledger.EntryDraft;
import app.mizan.ledger.Ledger;
import app.mizan.parties.Parties;
import app.mizan.purchasing.PurchaseOrder.Status;
import app.mizan.shared.Actor;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Dates;
import app.mizan.shared.FourEyes;
import app.mizan.shared.Money;
import app.mizan.shared.PricedLine.LineInput;
import app.mizan.shared.Reason;
import app.mizan.shared.Unique;
import app.mizan.stock.PieceCount;
import app.mizan.stock.Products;
import app.mizan.stock.Stock;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Ordering from suppliers and taking in what they send. */
@Service
public class PurchaseOrders {
  public record CreatePurchaseOrder(
      @NotNull Long supplierId,
      @NotNull Long warehouseId,
      @Nullable LocalDate expectedOn,
      @Size(max = 500) @Nullable String note,
      @NotEmpty @Size(max = 100) List<@Valid LineInput> lines) {}

  public record ReceiveGoods(
      @Nullable LocalDate date,
      @Size(max = 80) @Nullable String reference,
      @Size(max = 500) @Nullable String note,
      @NotEmpty @Size(max = 100) List<@Valid PieceCount> lines) {}

  private final PurchaseOrderRepository orders;
  private final GoodsReceiptRepository goodsReceipts;
  private final Parties parties;
  private final Products products;
  private final Stock stock;
  private final Ledger ledger;
  private final BusinessClock clock;

  PurchaseOrders(
      PurchaseOrderRepository orders,
      GoodsReceiptRepository goodsReceipts,
      Parties parties,
      Products products,
      Stock stock,
      Ledger ledger,
      BusinessClock clock) {
    this.orders = orders;
    this.goodsReceipts = goodsReceipts;
    this.parties = parties;
    this.products = products;
    this.stock = stock;
    this.ledger = ledger;
    this.clock = clock;
  }

  /** Every purchase order waits for a second person, however small it is. */
  @Transactional
  public String create(CreatePurchaseOrder command) {
    Unique.require(command.lines(), LineInput::productId);
    products.requireAll(command.lines().stream().map(LineInput::productId).toList());
    parties.require(Parties.Kind.SUPPLIER, command.supplierId());
    return orders.saveAndFlush(new PurchaseOrder(command, clock.today(), clock)).number();
  }

  @Transactional
  public String approve(String number) {
    PurchaseOrder order = in(number, Status.WAITING);
    FourEyes.require(order.createdBy(), order.total);
    order.status = Status.APPROVED;
    order.approvedBy = Actor.current().id();
    order.approvedAt = clock.now();
    return number;
  }

  @Transactional
  public String reject(String number, Reason command) {
    PurchaseOrder order = in(number, Status.WAITING);
    FourEyes.require(order.createdBy(), order.total);
    order.status = Status.REJECTED;
    order.reason = command.reason().strip();
    return number;
  }

  @Transactional
  public String cancel(String number, Reason command) {
    PurchaseOrder order = in(number, Status.WAITING, Status.APPROVED);
    order.status = Status.CANCELLED;
    order.reason = command.reason().strip();
    return number;
  }

  /**
   * Goods arrive before the bill does. Until then the ledger owes their value to an account of its
   * own, so that the stock is worth something from the first minute.
   */
  @Transactional
  public String receive(String number, ReceiveGoods command) {
    Unique.require(command.lines(), PieceCount::productId);
    LocalDate date = Dates.postingDate(command.date(), clock);
    PurchaseOrder order = in(number, Status.APPROVED, Status.PARTLY_RECEIVED);
    Dates.requireNotBefore(date, order.docDate());
    stock.lock(command.lines().stream().map(PieceCount::productId).toList());
    var receipt = new GoodsReceipt(order, command.reference(), command.note(), date, clock);
    List<Stock.Valued> pieces = new ArrayList<>();
    for (var arrived : command.lines()) {
      PurchaseOrder.Line line = lineOf(order, arrived.productId());
      int open = line.qty() - line.received;
      if (arrived.qty() > open) {
        throw BusinessRule.conflict("more_than_ordered", "This is more than what was ordered.")
            .with("open", open);
      }
      line.received += arrived.qty();
      long value = Money.times(line.unitPrice(), arrived.qty());
      receipt.add(line, arrived.qty(), value);
      pieces.add(new Stock.Valued(line.productId(), arrived.qty(), value));
    }
    boolean complete = order.lines.stream().allMatch(l -> l.received == l.qty());
    order.status = complete ? Status.RECEIVED : Status.PARTLY_RECEIVED;
    goodsReceipts.saveAndFlush(receipt);
    long value = pieces.stream().mapToLong(Stock.Valued::value).sum();
    Long entry =
        ledger.post(
            EntryDraft.of(date, "Goods receipt " + receipt.number())
                .source(receipt.number())
                .party(order.supplierId)
                .debit(AccountRole.INVENTORY, value)
                .credit(AccountRole.GRNI, value));
    stock.receive(Stock.MoveKind.RECEIPT, order.warehouseId, receipt.number(), entry, date, pieces);
    return receipt.number();
  }

  static PurchaseOrder.Line lineOf(PurchaseOrder order, long productId) {
    return order.lines.stream()
        .filter(l -> l.productId() == productId)
        .findFirst()
        .orElseThrow(
            () -> BusinessRule.invalid("not_on_order", "This product is not on the order."));
  }

  private PurchaseOrder in(String number, Status... allowed) {
    PurchaseOrder order =
        orders.findByNumber(number).orElseThrow(() -> BusinessRule.notFound(number));
    if (!List.of(allowed).contains(order.status)) {
      throw BusinessRule.conflict("wrong_status", "This is not possible any more, or not yet.")
          .with("status", order.status);
    }
    return order;
  }
}
