package app.mizan.stock;

import app.mizan.shared.BusinessClock;
import app.mizan.shared.Document;
import app.mizan.shared.DocumentLine;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
class StockTransfer extends Document {
  long fromId;
  long toId;
  String note;

  @OneToMany(cascade = CascadeType.ALL)
  @JoinColumn(name = "transfer_id", nullable = false, updatable = false)
  List<Line> lines = new ArrayList<>();

  protected StockTransfer() {}

  StockTransfer(Warehousing.Transfer command, LocalDate date, BusinessClock clock) {
    super(date, clock);
    this.fromId = command.fromId();
    this.toId = command.toId();
    this.note = command.note();
    for (var line : command.lines()) {
      lines.add(new Line(lines.size() + 1, line.productId(), line.qty()));
    }
  }

  @Entity(name = "StockTransferLine")
  @jakarta.persistence.Table(name = "stock_transfer_line")
  static class Line extends DocumentLine {
    int qty;

    protected Line() {}

    Line(int lineNo, long productId, int qty) {
      super(lineNo, productId);
      this.qty = qty;
    }
  }
}
