package app.mizan.purchasing;

import app.mizan.shared.BusinessClock;
import app.mizan.shared.Document;
import app.mizan.shared.Money;
import app.mizan.shared.PricedLine;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
class Bill extends Document {
  enum Status {
    HELD,
    POSTED,
    REJECTED
  }

  long orderId;
  long supplierId;
  String reference;
  LocalDate dueDate;

  @Enumerated(EnumType.STRING)
  Status status = Status.HELD;

  String reason;
  long net;
  long vat;
  long total;
  long paid;
  Long decidedBy;
  @Version int version;

  @OneToMany(cascade = CascadeType.ALL)
  @JoinColumn(name = "bill_id", nullable = false, updatable = false)
  @OrderBy("lineNo")
  List<Line> lines = new ArrayList<>();

  protected Bill() {}

  Bill(PurchaseOrder order, String reference, LocalDate date, int termsDays, BusinessClock clock) {
    super(date, clock);
    this.orderId = order.id();
    this.supplierId = order.supplierId;
    this.reference = reference;
    this.dueDate = date.plusDays(termsDays);
  }

  void add(PurchaseOrder.Line line, int qty, long unitPrice) {
    lines.add(new Line(lines.size() + 1, line, qty, unitPrice));
    net = PricedLine.sum(lines, PricedLine::net);
    vat = PricedLine.sum(lines, PricedLine::vat);
    total = net + vat;
  }

  long open() {
    return status == Status.POSTED ? total - paid : 0;
  }

  @Entity(name = "BillLine")
  @Table(name = "bill_line")
  static class Line extends PricedLine {
    long orderLineId;

    protected Line() {}

    Line(int no, PurchaseOrder.Line ordered, int qty, long unitPrice) {
      super(no, ordered.productId(), qty, unitPrice, Money.STANDARD_VAT_BP);
      this.orderLineId = ordered.id();
    }
  }
}
