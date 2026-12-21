package app.mizan.purchasing;

import app.mizan.shared.BusinessClock;
import app.mizan.shared.Document;
import app.mizan.shared.DocumentLine;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
class GoodsReceipt extends Document {
  long orderId;
  long supplierId;
  long warehouseId;
  String reference;
  String note;

  @OneToMany(cascade = CascadeType.ALL)
  @JoinColumn(name = "receipt_id", nullable = false, updatable = false)
  @OrderBy("lineNo")
  List<Line> lines = new ArrayList<>();

  protected GoodsReceipt() {}

  GoodsReceipt(
      PurchaseOrder order, String reference, String note, LocalDate date, BusinessClock clock) {
    super(date, clock);
    this.orderId = order.id();
    this.supplierId = order.supplierId;
    this.warehouseId = order.warehouseId;
    this.reference = reference;
    this.note = note;
  }

  void add(PurchaseOrder.Line line, int qty, long value) {
    lines.add(new Line(lines.size() + 1, line.id(), line.productId(), qty, value));
  }

  @Entity(name = "GoodsReceiptLine")
  @Table(name = "goods_receipt_line")
  static class Line extends DocumentLine {
    long orderLineId;
    int qty;
    long value;

    protected Line() {}

    Line(int no, long orderLineId, long productId, int qty, long value) {
      super(no, productId);
      this.orderLineId = orderLineId;
      this.qty = qty;
      this.value = value;
    }
  }
}
