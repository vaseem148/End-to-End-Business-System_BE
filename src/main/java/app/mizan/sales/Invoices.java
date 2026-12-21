package app.mizan.sales;

import app.mizan.ledger.AccountRole;
import app.mizan.ledger.EntryDraft;
import app.mizan.ledger.Ledger;
import app.mizan.ledger.MoneyMethod;
import app.mizan.parties.Parties;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Dates;
import app.mizan.shared.Money;
import app.mizan.shared.Unique;
import app.mizan.stock.MovingAverage;
import app.mizan.stock.PieceCount;
import app.mizan.stock.Stock;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Tax invoices, the money that comes in for them, and the credit notes that correct them. */
@Service
public class Invoices {
  public record InvoiceDelivery(@Nullable LocalDate date) {}

  public record InvoiceShare(
      @NotBlank String invoice, @Positive @Max(Money.MAX_AMOUNT) long amount) {}

  public record RecordReceipt(
      @NotNull Long customerId,
      @Nullable LocalDate date,
      @NotNull MoneyMethod method,
      @Size(max = 80) @Nullable String reference,
      @NotEmpty @Size(max = 100) List<@Valid InvoiceShare> invoices) {}

  public record CreditInvoice(
      @Nullable LocalDate date,
      @NotBlank @Size(max = 300) String reason,
      boolean restock,
      @NotEmpty @Size(max = 100) List<@Valid PieceCount> lines) {}

  private final InvoiceRepository invoices;
  private final DeliveryRepository deliveries;
  private final OrderRepository orders;
  private final ReceiptRepository receipts;
  private final CreditNoteRepository creditNotes;
  private final Parties parties;
  private final Stock stock;
  private final Ledger ledger;
  private final BusinessClock clock;

  Invoices(
      InvoiceRepository invoices,
      DeliveryRepository deliveries,
      OrderRepository orders,
      ReceiptRepository receipts,
      CreditNoteRepository creditNotes,
      Parties parties,
      Stock stock,
      Ledger ledger,
      BusinessClock clock) {
    this.invoices = invoices;
    this.deliveries = deliveries;
    this.orders = orders;
    this.receipts = receipts;
    this.creditNotes = creditNotes;
    this.parties = parties;
    this.stock = stock;
    this.ledger = ledger;
    this.clock = clock;
  }

  /** Bills one delivery, as it left the warehouse, at the prices of its order. */
  @Transactional
  public String invoice(String deliveryNumber, InvoiceDelivery command) {
    LocalDate date = Dates.postingDate(command.date(), clock);
    Delivery delivery =
        deliveries
            .findByNumber(deliveryNumber)
            .orElseThrow(() -> BusinessRule.notFound(deliveryNumber));
    if (delivery.invoiced) {
      throw BusinessRule.conflict("already_invoiced", "This delivery has its invoice already.");
    }
    Dates.requireNotBefore(date, delivery.docDate());
    SalesOrder order = orders.findById(delivery.orderId).orElseThrow();
    var customer = parties.require(Parties.Kind.CUSTOMER, order.customerId);
    var invoice =
        invoices.saveAndFlush(new Invoice(order, delivery, date, customer.termsDays(), clock));
    delivery.invoiced = true;
    ledger.post(
        EntryDraft.of(date, "Invoice " + invoice.number() + ", " + customer.name())
            .source(invoice.number())
            .party(customer.id())
            .debit(AccountRole.RECEIVABLE, invoice.total)
            .credit(AccountRole.SALES, invoice.net)
            .credit(AccountRole.VAT_OUTPUT, invoice.vat));
    return invoice.number();
  }

  /** Money from a customer, for one invoice or many, in full or in part. */
  @Transactional
  public String receive(RecordReceipt command) {
    Unique.require(command.invoices(), InvoiceShare::invoice);
    LocalDate date = Dates.postingDate(command.date(), clock);
    var customer = parties.require(Parties.Kind.CUSTOMER, command.customerId());
    var open =
        invoices
            .findByNumberInOrderById(
                command.invoices().stream().map(InvoiceShare::invoice).toList())
            .stream()
            .collect(Collectors.toMap(Invoice::number, Function.identity()));
    long amount = 0;
    for (var share : command.invoices()) {
      Invoice invoice = open.get(share.invoice());
      if (invoice == null || invoice.customerId != customer.id()) {
        throw BusinessRule.notFound(share.invoice());
      }
      Dates.requireNotBefore(date, invoice.docDate());
      if (share.amount() > invoice.open()) {
        throw BusinessRule.conflict(
                "not_overpaid", "This is more than what is still open on " + share.invoice() + ".")
            .with("open", invoice.open());
      }
      invoice.received += share.amount();
      amount = Math.addExact(amount, share.amount());
    }
    var receipt = new Receipt(command, amount, date, clock);
    for (var share : command.invoices()) {
      receipt.allocations.add(
          new Receipt.Allocation(open.get(share.invoice()).id(), share.amount()));
    }
    receipts.saveAndFlush(receipt);
    ledger.post(
        EntryDraft.of(date, "Receipt " + receipt.number() + ", " + customer.name())
            .source(receipt.number())
            .party(customer.id())
            .debit(command.method().account(), amount)
            .credit(AccountRole.RECEIVABLE, amount));
    return receipt.number();
  }

  /**
   * Takes back an invoice in full or in part. What is still open on it is reduced; what was paid
   * already goes back to the customer from the bank.
   */
  @Transactional
  public String credit(String invoiceNumber, CreditInvoice command) {
    Unique.require(command.lines(), PieceCount::productId);
    LocalDate date = Dates.postingDate(command.date(), clock);
    Invoice invoice =
        invoices
            .findByNumber(invoiceNumber)
            .orElseThrow(() -> BusinessRule.notFound(invoiceNumber));
    Dates.requireNotBefore(date, invoice.docDate());
    if (command.restock()) {
      stock.lock(command.lines().stream().map(PieceCount::productId).toList());
    }
    var note = new CreditNote(invoice, command.reason().strip(), command.restock(), date, clock);
    List<Stock.Valued> back = new ArrayList<>();
    for (var wanted : command.lines()) {
      Invoice.Line line =
          invoice.lines.stream()
              .filter(l -> l.productId() == wanted.productId())
              .findFirst()
              .orElseThrow(() ->
                  BusinessRule.invalid("not_on_order", "This product is not on the invoice."));
      int from = line.credited;
      int to = from + wanted.qty();
      if (to > line.qty()) {
        throw BusinessRule.conflict(
                "not_credited_twice", "This is more than what is left to credit.")
            .with("open", line.qty() - from);
      }
      long cost = MovingAverage.slice(line.cost, from, to, line.qty());
      long vat = MovingAverage.slice(line.vat(), from, to, line.qty());
      note.add(line, wanted.qty(), Money.times(line.unitPrice(), wanted.qty()), vat, cost);
      line.credited = to;
      back.add(new Stock.Valued(line.productId(), wanted.qty(), cost));
    }
    note.applied = Math.min(invoice.open(), note.total);
    note.refunded = note.total - note.applied;
    invoice.credited += note.applied;
    creditNotes.saveAndFlush(note);
    long cost = command.restock() ? back.stream().mapToLong(Stock.Valued::value).sum() : 0;
    Long entry =
        ledger.post(
            EntryDraft.of(date, "Credit note " + note.number() + " for " + invoice.number())
                .source(note.number())
                .party(invoice.customerId)
                .debit(AccountRole.SALES_RETURNS, note.net)
                .debit(AccountRole.VAT_OUTPUT, note.vat)
                .debit(AccountRole.INVENTORY, cost)
                .credit(AccountRole.RECEIVABLE, note.applied)
                .credit(AccountRole.BANK, note.refunded)
                .credit(AccountRole.COGS, cost));
    if (command.restock()) {
      stock.receive(Stock.MoveKind.RETURN, invoice.warehouseId, note.number(), entry, date, back);
    }
    return note.number();
  }
}
