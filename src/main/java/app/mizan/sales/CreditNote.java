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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
class CreditNote extends Document {
  long invoiceId;
  long customerId;
  long warehouseId;
  String reason;
  boolean restocked;
  long net;
  long vat;
  long total;
  long applied;
  long refunded;

  @OneToMany(cascade = CascadeType.ALL)
  @JoinColumn(name = "credit_note_id", nullable = false, updatable = false)
  @OrderBy("lineNo")
  List<Line> lines = new ArrayList<>();

  protected CreditNote() {}

  CreditNote(
      Invoice invoice, String reason, boolean restocked, LocalDate date, BusinessClock clock) {
    super(date, clock);
    this.invoiceId = invoice.id();
    this.customerId = invoice.customerId;
    this.warehouseId = invoice.warehouseId;
    this.reason = reason;
    this.restocked = restocked;
  }

  void add(Invoice.Line line, int qty, long lineNet, long lineVat, long cost) {
    lines.add(new Line(lines.size() + 1, line.id(), line.productId(), qty, lineNet, lineVat, cost));
    net += lineNet;
    vat += lineVat;
    total = net + vat;
  }

  @Entity(name = "CreditNoteLine")
  @Table(name = "credit_note_line")
  static class Line extends DocumentLine {
    long invoiceLineId;
    int qty;
    long net;
    long vat;
    long cost;

    protected Line() {}

    Line(int no, long invoiceLineId, long productId, int qty, long net, long vat, long cost) {
      super(no, productId);
      this.invoiceLineId = invoiceLineId;
      this.qty = qty;
      this.net = net;
      this.vat = vat;
      this.cost = cost;
    }
  }
}
