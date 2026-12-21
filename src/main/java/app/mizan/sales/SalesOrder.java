package app.mizan.sales;

import app.mizan.shared.BusinessClock;
import app.mizan.shared.Document;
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
class SalesOrder extends Document {
  enum Status {
    DRAFT,
    WAITING,
    CONFIRMED,
    PARTLY_DELIVERED,
    DELIVERED,
    REJECTED,
    CANCELLED
  }

  Long quotationId;
  long customerId;
  long warehouseId;
  LocalDate promisedOn;

  @Enumerated(EnumType.STRING)
  Status status = Status.DRAFT;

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

  protected SalesOrder() {}

  SalesOrder(Orders.CreateOrder command, LocalDate date, int vatBp, BusinessClock clock) {
    super(date, clock);
    customerId = command.customerId();
    warehouseId = command.warehouseId();
    promisedOn = command.promisedOn() == null ? date.plusDays(3) : command.promisedOn();
    note = command.note();
    for (var line : command.lines()) lines.add(new Line(lines.size() + 1, line, vatBp));
    net = PricedLine.sum(lines, PricedLine::net);
    vat = PricedLine.sum(lines, PricedLine::vat);
    total = net + vat;
  }

  @Entity(name = "SalesOrderLine")
  @Table(name = "sales_order_line")
  static class Line extends PricedLine {
    int reserved;
    int delivered;

    protected Line() {}

    Line(int no, LineInput input, int vatBp) {
      super(no, input.productId(), input.qty(), input.unitPrice(), vatBp);
    }
  }
}
