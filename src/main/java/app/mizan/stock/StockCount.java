package app.mizan.stock;

import app.mizan.shared.BusinessClock;
import app.mizan.shared.Document;
import app.mizan.shared.DocumentLine;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
class StockCount extends Document {
  long warehouseId;
  String note;

  @OneToMany(cascade = CascadeType.ALL)
  @JoinColumn(name = "count_id", nullable = false, updatable = false)
  List<Line> lines = new ArrayList<>();

  protected StockCount() {}

  StockCount(long warehouseId, String note, LocalDate date, BusinessClock clock) {
    super(date, clock);
    this.warehouseId = warehouseId;
    this.note = note;
  }

  void add(long productId, int expected, int counted, long value) {
    lines.add(new Line(lines.size() + 1, productId, expected, counted, value));
  }

  @Entity(name = "StockCountLine")
  @Table(name = "stock_count_line")
  static class Line extends DocumentLine {
    int expected;
    int counted;
    long value;

    protected Line() {}

    Line(int lineNo, long productId, int expected, int counted, long value) {
      super(lineNo, productId);
      this.expected = expected;
      this.counted = counted;
      this.value = value;
    }
  }
}
