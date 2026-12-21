package app.mizan.sales;

import app.mizan.ledger.AccountRole;
import app.mizan.ledger.ClosingCheck;
import app.mizan.ledger.EntryDraft;
import app.mizan.ledger.Ledger;
import app.mizan.parties.Parties;
import app.mizan.sales.SalesOrder.Status;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Sales orders: promise goods, check credit, deliver. */
@Service
public class Orders implements ClosingCheck {
  public record CreateOrder(
      @NotNull Long customerId,
      @NotNull Long warehouseId,
      @Nullable LocalDate promisedOn,
      @Size(max = 500) @Nullable String note,
      @NotEmpty @Size(max = 100) List<@Valid LineInput> lines) {}

  public record Deliver(
      @Nullable LocalDate date,
      @Size(max = 500) @Nullable String note,
      @NotEmpty @Size(max = 100) List<@Valid PieceCount> lines) {}

  private final OrderRepository orders;
  private final DeliveryRepository deliveries;
  private final Parties parties;
  private final Products products;
  private final Stock stock;
  private final Ledger ledger;
  private final JdbcClient db;
  private final BusinessClock clock;

  Orders(
      OrderRepository orders,
      DeliveryRepository deliveries,
      Parties parties,
      Products products,
      Stock stock,
      Ledger ledger,
      JdbcClient db,
      BusinessClock clock) {
    this.orders = orders;
    this.deliveries = deliveries;
    this.parties = parties;
    this.products = products;
    this.stock = stock;
    this.ledger = ledger;
    this.db = db;
    this.clock = clock;
  }

  @Transactional
  public String create(CreateOrder command) {
    Unique.require(command.lines(), LineInput::productId);
    products.requireAll(command.lines().stream().map(LineInput::productId).toList());
    var customer = parties.require(Parties.Kind.CUSTOMER, command.customerId());
    int vatBp = customer.export() ? 0 : Money.STANDARD_VAT_BP;
    return orders.saveAndFlush(new SalesOrder(command, clock.today(), vatBp, clock)).number();
  }

  /** Promises the goods. Above the credit limit of the customer, somebody else has to agree. */
  @Transactional
  public String confirm(String number) {
    SalesOrder order = in(number, Status.DRAFT);
    var customer = parties.lock(Parties.Kind.CUSTOMER, order.customerId);
    if (Math.addExact(exposure(customer.id()), order.total) > customer.creditLimit()) {
      order.status = Status.WAITING;
    } else {
      reserve(order);
    }
    orders.flush();
    return number;
  }

  @Transactional
  public String approve(String number) {
    SalesOrder order = in(number, Status.WAITING);
    FourEyes.require(order.createdBy(), order.total);
    order.approvedBy = Actor.current().id();
    order.approvedAt = clock.now();
    reserve(order);
    orders.flush();
    return number;
  }

  @Transactional
  public String reject(String number, Reason command) {
    SalesOrder order = in(number, Status.WAITING);
    FourEyes.require(order.createdBy(), order.total);
    order.status = Status.REJECTED;
    order.reason = command.reason().strip();
    return number;
  }

  /** Before the first delivery an order can still be called off. Its goods are free again. */
  @Transactional
  public String cancel(String number, Reason command) {
    SalesOrder order = in(number, Status.DRAFT, Status.WAITING, Status.CONFIRMED);
    stock.lockReservations(
        order.warehouseId, order.lines.stream().map(SalesOrder.Line::productId).toList());
    for (var line : order.lines) line.reserved = 0;
    order.status = Status.CANCELLED;
    order.reason = command.reason().strip();
    orders.flush();
    return number;
  }

  /** Goods leave the warehouse. Their cost leaves the inventory account in the same moment. */
  @Transactional
  public String deliver(String number, Deliver command) {
    Unique.require(command.lines(), PieceCount::productId);
    LocalDate date = Dates.postingDate(command.date(), clock);
    SalesOrder order = in(number, Status.CONFIRMED, Status.PARTLY_DELIVERED);
    Dates.requireNotBefore(date, order.docDate());
    List<Stock.Quantity> pieces = new ArrayList<>();
    for (var wanted : command.lines()) {
      SalesOrder.Line line = lineOf(order, wanted.productId());
      int open = line.qty() - line.delivered;
      if (wanted.qty() > open) {
        throw BusinessRule.conflict(
                "more_than_ordered", "This is more than what is still to deliver.")
            .with("open", open);
      }
      pieces.add(new Stock.Quantity(wanted.productId(), wanted.qty()));
    }
    List<Stock.Valued> costs = stock.costOf(pieces);
    var delivery = new Delivery(order, command.note(), date, clock);
    for (var cost : costs) {
      SalesOrder.Line line = lineOf(order, cost.productId());
      line.reserved -= cost.qty();
      line.delivered += cost.qty();
      delivery.add(line, cost.qty(), cost.value());
    }
    boolean complete = order.lines.stream().allMatch(l -> l.delivered == l.qty());
    order.status = complete ? Status.DELIVERED : Status.PARTLY_DELIVERED;
    // The reservation has to be released before the goods go, or more would be promised than is
    // left on the shelf.
    orders.flush();
    deliveries.saveAndFlush(delivery);

    long cost = costs.stream().mapToLong(Stock.Valued::value).sum();
    Long entry =
        ledger.post(
            EntryDraft.of(date, "Delivery " + delivery.number())
                .source(delivery.number())
                .party(order.customerId)
                .debit(AccountRole.COGS, cost)
                .credit(AccountRole.INVENTORY, cost));
    stock.issue(Stock.MoveKind.DELIVERY, order.warehouseId, delivery.number(), entry, date, costs);
    return delivery.number();
  }

  @Override
  @Transactional(readOnly = true)
  public List<Issue> openIn(LocalDate month) {
    var numbers =
        db.sql(
                """
                select number from delivery
                where not invoiced and doc_date >= :m and doc_date < :next order by number
                """)
            .param("m", month)
            .param("next", month.plusMonths(1))
            .query(String.class)
            .list();
    return numbers.isEmpty()
        ? List.of()
        : List.of(new Issue("deliveries_not_invoiced", numbers, true));
  }

  /** What the customer owes, and what will be owed for orders that are under way. */
  private long exposure(long customerId) {
    return db.sql(
            """
            select cast(
                coalesce((select sum(open) from invoice where customer_id = :c), 0)
              + coalesce((
                  select sum(o.total - coalesce(
                    (select sum(i.total) from invoice i where i.order_id = o.id), 0))
                  from sales_order o
                  where o.customer_id = :c
                    and o.status in ('CONFIRMED', 'PARTLY_DELIVERED', 'DELIVERED')), 0)
              as bigint)
            """)
        .param("c", customerId)
        .query(Long.class)
        .single();
  }

  private void reserve(SalesOrder order) {
    stock.requireFree(
        order.warehouseId,
        order.lines.stream().map(l -> new Stock.Quantity(l.productId(), l.qty())).toList());
    for (var line : order.lines) line.reserved = line.qty();
    order.status = Status.CONFIRMED;
  }

  private static SalesOrder.Line lineOf(SalesOrder order, long productId) {
    return order.lines.stream()
        .filter(l -> l.productId() == productId)
        .findFirst()
        .orElseThrow(
            () -> BusinessRule.invalid("not_on_order", "This product is not on the order."));
  }

  private SalesOrder in(String number, Status... allowed) {
    SalesOrder order = orders.findByNumber(number).orElseThrow(() -> BusinessRule.notFound(number));
    if (!List.of(allowed).contains(order.status)) {
      throw BusinessRule.conflict("wrong_status", "This is not possible any more, or not yet.")
          .with("status", order.status);
    }
    return order;
  }
}
