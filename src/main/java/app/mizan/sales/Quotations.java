package app.mizan.sales;

import app.mizan.parties.Parties;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Money;
import app.mizan.shared.PricedLine.LineInput;
import app.mizan.shared.Unique;
import app.mizan.stock.Products;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Quotations {
  public record CreateQuotation(
      @NotNull Long customerId,
      @NotNull Long warehouseId,
      @Nullable LocalDate validUntil,
      @Size(max = 500) @Nullable String note,
      @NotEmpty @Size(max = 100) List<@Valid LineInput> lines) {}

  private final QuotationRepository quotations;
  private final OrderRepository orders;
  private final Parties parties;
  private final Products products;
  private final BusinessClock clock;

  Quotations(
      QuotationRepository quotations,
      OrderRepository orders,
      Parties parties,
      Products products,
      BusinessClock clock) {
    this.quotations = quotations;
    this.orders = orders;
    this.parties = parties;
    this.products = products;
    this.clock = clock;
  }

  @Transactional
  public String create(CreateQuotation command) {
    Unique.require(command.lines(), LineInput::productId);
    products.requireAll(command.lines().stream().map(LineInput::productId).toList());
    var customer = parties.require(Parties.Kind.CUSTOMER, command.customerId());
    LocalDate today = clock.today();
    if (command.validUntil() != null && command.validUntil().isBefore(today)) {
      throw BusinessRule.invalid("date_in_past", "The offer has to be valid today at least.");
    }
    int vatBp = customer.export() ? 0 : Money.STANDARD_VAT_BP;
    return quotations.saveAndFlush(new Quotation(command, today, vatBp, clock)).number();
  }

  /** The customer said yes: the offer becomes an order with the same lines and prices. */
  @Transactional
  public String accept(String number) {
    Quotation quotation = open(number);
    if (quotation.validUntil.isBefore(clock.today())) {
      throw BusinessRule.conflict("offer_expired", "This offer has expired. Make a new one.");
    }
    var customer = parties.require(Parties.Kind.CUSTOMER, quotation.customerId);
    var lines =
        quotation.lines.stream()
            .map(l -> new LineInput(l.productId(), l.qty(), l.unitPrice()))
            .toList();
    var command =
        new Orders.CreateOrder(
            quotation.customerId, quotation.warehouseId, null, quotation.note, lines);
    int vatBp = customer.export() ? 0 : Money.STANDARD_VAT_BP;
    var order = new SalesOrder(command, clock.today(), vatBp, clock);
    order.quotationId = quotation.id();
    quotation.status = Quotation.Status.ACCEPTED;
    return orders.saveAndFlush(order).number();
  }

  @Transactional
  public String decline(String number) {
    open(number).status = Quotation.Status.DECLINED;
    return number;
  }

  private Quotation open(String number) {
    Quotation quotation =
        quotations.findByNumber(number).orElseThrow(() -> BusinessRule.notFound(number));
    if (quotation.status != Quotation.Status.OPEN) {
      throw BusinessRule.conflict("wrong_status", "This offer has been answered already.")
          .with("status", quotation.status);
    }
    return quotation;
  }
}
