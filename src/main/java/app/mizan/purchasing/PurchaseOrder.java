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
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
class PurchaseOrder extends Document {
  enum Status {
    WAITING,
    APPROVED,
    PARTLY_RECEIVED,
    RECEIVED,
    REJECTED,
    CANCELLED
  }

  long supplierId;
  long warehouseId;
  LocalDate expectedOn;

  @Enumerated(EnumType.STRING)
  Status status = Status.WAITING;

  String note;
  String reason;
  long net;
  long vat;
  long total;
  Long approvedBy;
  Instant approvedAt;
  @Version int version;

  @OneToMany(cascade = CascadeType.ALL)
  @JoinColumn(name = "order_id", nullable = false, updatable = false)
  @OrderBy("lineNo")
  List<Line> lines = new ArrayList<>();

  protected PurchaseOrder() {}

  PurchaseOrder(PurchaseOrders.CreatePurchaseOrder command, LocalDate date, BusinessClock clock) {
    super(date, clock);
    supplierId = command.supplierId();
    warehouseId = command.warehouseId();
    expectedOn = command.expectedOn() == null ? date.plusDays(7) : command.expectedOn();
    note = command.note();
    for (var line : command.lines()) lines.add(new Line(lines.size() + 1, line));
    net = PricedLine.sum(lines, PricedLine::net);
    vat = PricedLine.sum(lines, PricedLine::vat);
    total = net + vat;
  }

  @Entity(name = "PurchaseOrderLine")
  @Table(name = "purchase_order_line")
  static class Line extends PricedLine {
    int received;
    int billed;

    protected Line() {}

    Line(int no, LineInput input) {
      super(no, input.productId(), input.qty(), input.unitPrice(), Money.STANDARD_VAT_BP);
    }
  }
}
