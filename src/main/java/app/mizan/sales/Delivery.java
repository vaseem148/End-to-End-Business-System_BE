package app.mizan.sales;

import app.mizan.shared.BusinessClock;
import app.mizan.shared.Document;
import app.mizan.shared.DocumentLine;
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
class Delivery extends Document {
  long orderId;
  long customerId;
  long warehouseId;
  boolean invoiced;
  String note;
  @Version int version;

  @OneToMany(cascade = CascadeType.ALL)
  @JoinColumn(name = "delivery_id", nullable = false, updatable = false)
  @OrderBy("lineNo")
  List<Line> lines = new ArrayList<>();

  protected Delivery() {}

  Delivery(SalesOrder order, String note, LocalDate date, BusinessClock clock) {
    super(date, clock);
    this.orderId = order.id();
    this.customerId = order.customerId;
    this.warehouseId = order.warehouseId;
    this.note = note;
  }

  void add(SalesOrder.Line line, int qty, long cost) {
    lines.add(new Line(lines.size() + 1, line.id(), line.productId(), qty, cost));
  }

  @Entity(name = "DeliveryLine")
  @Table(name = "delivery_line")
  static class Line extends DocumentLine {
    long orderLineId;
    int qty;
    long cost;

    protected Line() {}

    Line(int no, long orderLineId, long productId, int qty, long cost) {
      super(no, productId);
      this.orderLineId = orderLineId;
      this.qty = qty;
      this.cost = cost;
    }
  }
}
