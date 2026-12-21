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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
class Quotation extends Document {
  enum Status {
    OPEN,
    ACCEPTED,
    DECLINED
  }

  long customerId;
  long warehouseId;
  LocalDate validUntil;

  @Enumerated(EnumType.STRING)
  Status status = Status.OPEN;

  String note;
  long net;
  long vat;
  long total;
  @Version int version;

  @OneToMany(cascade = CascadeType.ALL)
  @JoinColumn(name = "quotation_id", nullable = false, updatable = false)
  @OrderBy("lineNo")
  List<Line> lines = new ArrayList<>();

  protected Quotation() {}

  Quotation(Quotations.CreateQuotation command, LocalDate date, int vatBp, BusinessClock clock) {
    super(date, clock);
    customerId = command.customerId();
    warehouseId = command.warehouseId();
    validUntil = command.validUntil() == null ? date.plusDays(14) : command.validUntil();
    note = command.note();
    for (var line : command.lines()) lines.add(new Line(lines.size() + 1, line, vatBp));
    net = PricedLine.sum(lines, PricedLine::net);
    vat = PricedLine.sum(lines, PricedLine::vat);
    total = net + vat;
  }

  @Entity(name = "QuotationLine")
  @Table(name = "quotation_line")
  static class Line extends PricedLine {
    protected Line() {}

    Line(int no, LineInput input, int vatBp) {
      super(no, input.productId(), input.qty(), input.unitPrice(), vatBp);
    }
  }
}
