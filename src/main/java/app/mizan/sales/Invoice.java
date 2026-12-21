package app.mizan.sales;

import app.mizan.shared.BusinessClock;
import app.mizan.shared.Document;
import app.mizan.shared.PricedLine;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
class Invoice extends Document {
  long deliveryId;
  long orderId;
  long customerId;
  long warehouseId;
  LocalDate dueDate;
  String note;
  long net;
  long vat;
  long total;
  long received;
  long credited;
  @Version int version;

  @OneToMany(cascade = CascadeType.ALL)
  @JoinColumn(name = "invoice_id", nullable = false, updatable = false)
  @OrderBy("lineNo")
  List<Line> lines = new ArrayList<>();

  protected Invoice() {}

  /** Bills what was delivered, at the prices of the order. */
  Invoice(SalesOrder order, Delivery delivery, LocalDate date, int termsDays, BusinessClock clock) {
    super(date, clock);
    deliveryId = delivery.id();
    orderId = order.id();
    customerId = order.customerId;
    warehouseId = order.warehouseId;
    dueDate = date.plusDays(termsDays);
    for (var d : delivery.lines) {
      var ordered =
          order.lines.stream().filter(l -> l.id() == d.orderLineId).findFirst().orElseThrow();
      lines.add(new Line(lines.size() + 1, ordered, d.qty, d.cost));
    }
    net = PricedLine.sum(lines, PricedLine::net);
    vat = PricedLine.sum(lines, PricedLine::vat);
    total = net + vat;
  }

  long open() {
    return total - received - credited;
  }

  @Entity(name = "InvoiceLine")
  @Table(name = "invoice_line")
  static class Line extends PricedLine {
    long cost;
    int credited;

    protected Line() {}

    Line(int no, SalesOrder.Line ordered, int qty, long cost) {
      super(no, ordered.productId(), qty, ordered.unitPrice(), ordered.vatBp());
      this.cost = cost;
    }
  }
}
