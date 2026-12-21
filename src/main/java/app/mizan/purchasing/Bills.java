package app.mizan.purchasing;

import app.mizan.ledger.AccountRole;
import app.mizan.ledger.ClosingCheck;
import app.mizan.ledger.EntryDraft;
import app.mizan.ledger.Ledger;
import app.mizan.ledger.MoneyMethod;
import app.mizan.parties.Parties;
import app.mizan.purchasing.ThreeWayMatch.Difference;
import app.mizan.shared.Actor;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Dates;
import app.mizan.shared.Money;
import app.mizan.shared.PricedLine.LineInput;
import app.mizan.shared.Reason;
import app.mizan.shared.Unique;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What suppliers want from us, and whether they get it. */
@Service
public class Bills implements ClosingCheck {
  public record EnterBill(
      @Nullable LocalDate date,
      @NotBlank @Size(max = 60) String reference,
      @NotEmpty @Size(max = 100) List<@Valid LineInput> lines) {}

  public record BillShare(@NotBlank String bill, @Positive @Max(Money.MAX_AMOUNT) long amount) {}

  public record PaySupplier(
      @NotNull Long supplierId,
      @Nullable LocalDate date,
      @NotNull MoneyMethod method,
      @Size(max = 80) @Nullable String reference,
      @NotEmpty @Size(max = 100) List<@Valid BillShare> bills) {}

  private final BillRepository bills;
  private final PurchaseOrderRepository orders;
  private final PaymentRepository payments;
  private final Parties parties;
  private final Ledger ledger;
  private final JdbcClient db;
  private final BusinessClock clock;

  Bills(
      BillRepository bills,
      PurchaseOrderRepository orders,
      PaymentRepository payments,
      Parties parties,
      Ledger ledger,
      JdbcClient db,
      BusinessClock clock) {
    this.bills = bills;
    this.orders = orders;
    this.payments = payments;
    this.parties = parties;
    this.ledger = ledger;
    this.db = db;
    this.clock = clock;
  }

  /** Enters the bill of a supplier. It is posted if it matches, and held if it does not. */
  @Transactional
  public String enter(String orderNumber, EnterBill command) {
    Unique.require(command.lines(), LineInput::productId);
    LocalDate date = Dates.postingDate(command.date(), clock);
    PurchaseOrder order =
        orders.findByNumber(orderNumber).orElseThrow(() -> BusinessRule.notFound(orderNumber));
    if (order.approvedBy == null) {
      throw BusinessRule.conflict("wrong_status", "This order was never approved.")
          .with("status", order.status);
    }
    Dates.requireNotBefore(date, order.docDate());
    var supplier = parties.require(Parties.Kind.SUPPLIER, order.supplierId);
    var bill = new Bill(order, command.reference().strip(), date, supplier.termsDays(), clock);
    for (var line : command.lines()) {
      bill.add(PurchaseOrders.lineOf(order, line.productId()), line.qty(), line.unitPrice());
    }
    boolean matches = differences(bill, order).isEmpty();
    if (matches) bill.status = Bill.Status.POSTED;
    bills.saveAndFlush(bill);
    if (matches) post(bill, order, supplier.name(), date);
    return bill.number();
  }

  /** Compares a held bill again, for example after the missing goods have arrived. */
  @Transactional
  public String matchAgain(String number) {
    Bill bill = held(number);
    PurchaseOrder order = orders.findLockedById(bill.orderId).orElseThrow();
    if (differences(bill, order).isEmpty()) {
      bill.status = Bill.Status.POSTED;
      post(bill, order, supplierOf(bill), clock.today());
    }
    return number;
  }

  /** Somebody decided to pay the higher price. The difference is an expense, not stock value. */
  @Transactional
  public String acceptDifference(String number, Reason command) {
    Bill bill = held(number);
    PurchaseOrder order = orders.findLockedById(bill.orderId).orElseThrow();
    if (differences(bill, order).stream()
        .anyMatch(d -> d.reason() == ThreeWayMatch.Reason.QUANTITY)) {
      throw BusinessRule.conflict(
          "not_billed_before_received", "Goods cannot be billed before they arrive.");
    }
    decide(bill, Bill.Status.POSTED, command);
    post(bill, order, supplierOf(bill), clock.today());
    return number;
  }

  /** The bill goes back to the supplier. It keeps its number, and never reaches the ledger. */
  @Transactional
  public String reject(String number, Reason command) {
    decide(held(number), Bill.Status.REJECTED, command);
    return number;
  }

  @Transactional
  public String pay(PaySupplier command) {
    Unique.require(command.bills(), BillShare::bill);
    LocalDate date = Dates.postingDate(command.date(), clock);
    var supplier = parties.require(Parties.Kind.SUPPLIER, command.supplierId());
    var open =
        bills
            .findByNumberInOrderById(command.bills().stream().map(BillShare::bill).toList())
            .stream()
            .collect(Collectors.toMap(Bill::number, Function.identity()));
    long amount = 0;
    for (var share : command.bills()) {
      Bill bill = open.get(share.bill());
      if (bill == null || bill.supplierId != supplier.id()) {
        throw BusinessRule.notFound(share.bill());
      }
      Dates.requireNotBefore(date, bill.docDate());
      if (share.amount() > bill.open()) {
        throw BusinessRule.conflict(
                "bill_not_overpaid",
                "This is more than what is still open on " + share.bill() + ".")
            .with("open", bill.open());
      }
      bill.paid += share.amount();
      amount = Math.addExact(amount, share.amount());
    }
    var payment = new Payment(command, amount, date, clock);
    for (var share : command.bills()) {
      payment.allocations.add(new Payment.Allocation(open.get(share.bill()).id(), share.amount()));
    }
    payments.saveAndFlush(payment);
    ledger.post(
        EntryDraft.of(date, "Payment " + payment.number() + ", " + supplier.name())
            .source(payment.number())
            .party(supplier.id())
            .debit(AccountRole.PAYABLE, amount)
            .credit(command.method().account(), amount));
    return payment.number();
  }

  /** Why a bill is held; empty for all others. */
  @Transactional
  public List<Difference> differences(String number) {
    Bill bill = bills.findByNumber(number).orElseThrow(() -> BusinessRule.notFound(number));
    if (bill.status != Bill.Status.HELD) return List.of();
    return differences(bill, orders.findLockedById(bill.orderId).orElseThrow());
  }

  @Override
  @Transactional(readOnly = true)
  public List<Issue> openIn(LocalDate month) {
    var held =
        db.sql(
                """
                select number from bill
                where status = 'HELD' and doc_date >= :m and doc_date < :next order by number
                """)
            .param("m", month)
            .param("next", month.plusMonths(1))
            .query(String.class)
            .list();
    return held.isEmpty() ? List.of() : List.of(new Issue("bills_held", held, false));
  }

  private void post(Bill bill, PurchaseOrder order, String supplier, LocalDate date) {
    long atOrderPrice = 0;
    for (var line : bill.lines) {
      var ordered = PurchaseOrders.lineOf(order, line.productId());
      ordered.billed += line.qty();
      atOrderPrice += Money.times(ordered.unitPrice(), line.qty());
    }
    ledger.post(
        EntryDraft.of(date, "Bill " + bill.number() + ", " + supplier + " " + bill.reference)
            .source(bill.number())
            .party(bill.supplierId)
            .debit(AccountRole.GRNI, atOrderPrice)
            .debit(AccountRole.PRICE_DIFFERENCE, bill.net - atOrderPrice)
            .debit(AccountRole.VAT_INPUT, bill.vat)
            .credit(AccountRole.PAYABLE, bill.total));
  }

  private static List<Difference> differences(Bill bill, PurchaseOrder order) {
    return ThreeWayMatch.compare(
        bill.lines.stream()
            .map(l -> {
              var ordered = PurchaseOrders.lineOf(order, l.productId());
              return new ThreeWayMatch.Input(
                  l.productId(),
                  l.qty(),
                  l.unitPrice(),
                  ordered.received,
                  ordered.billed,
                  ordered.unitPrice());
            })
            .toList());
  }

  private String supplierOf(Bill bill) {
    return parties.require(Parties.Kind.SUPPLIER, bill.supplierId).name();
  }

  private void decide(Bill bill, Bill.Status status, Reason command) {
    bill.status = status;
    bill.reason = command.reason().strip();
    bill.decidedBy = Actor.current().id();
  }

  private Bill held(String number) {
    Bill bill = bills.findByNumber(number).orElseThrow(() -> BusinessRule.notFound(number));
    if (bill.status != Bill.Status.HELD) {
      throw BusinessRule.conflict("wrong_status", "This bill is not held.")
          .with("status", bill.status);
    }
    return bill;
  }
}
