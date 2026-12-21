package app.mizan.stock;

import app.mizan.ledger.AccountRole;
import app.mizan.ledger.EntryDraft;
import app.mizan.ledger.Ledger;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Money;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The warehouse side of a posting. Rows are always locked in the order of the product id, then the
 * document takes its number, then the journal: two documents can wait for each other, but never in
 * a circle.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class Stock {
  public enum MoveKind {
    OPENING,
    RECEIPT,
    DELIVERY,
    RETURN,
    TRANSFER,
    COUNT
  }

  public record Quantity(long productId, int qty) {}

  /** Pieces and what they are worth. */
  public record Valued(long productId, int qty, long value) {}

  public record Shortage(
      long productId, String sku, String nameEn, String nameAr, int wanted, int free) {}

  record Level(int onHand, int reserved) {
    int free() {
      return onHand - reserved;
    }
  }

  record Value(int onHand, long value, long lastCost) {}

  private final JdbcClient db;
  private final BusinessClock clock;
  private final Ledger ledger;

  Stock(JdbcClient db, BusinessClock clock, Ledger ledger) {
    this.db = db;
    this.clock = clock;
    this.ledger = ledger;
  }

  public void requireWarehouse(long id) {
    boolean known =
        db.sql("select exists (select 1 from warehouse where id = :id)")
            .param("id", id)
            .query(Boolean.class)
            .single();
    if (!known) throw BusinessRule.notFound("warehouse");
  }

  /** Locks the levels of these products and makes sure that enough pieces are free. */
  public void requireFree(long warehouseId, List<Quantity> wanted) {
    requireWarehouse(warehouseId);
    Map<Long, Level> levels =
        lockLevels(warehouseId, wanted.stream().map(Quantity::productId).toList());
    List<Shortage> shortages = new ArrayList<>();
    for (Quantity q : wanted) {
      int free = levels.getOrDefault(q.productId(), new Level(0, 0)).free();
      if (free < q.qty()) {
        shortages.add(
            db.sql(
                    """
                    select id as product_id, sku, name_en, name_ar,
                           cast(:wanted as int) as wanted, cast(:free as int) as free
                    from product where id = :id
                    """)
                .param("wanted", q.qty())
                .param("free", free)
                .param("id", q.productId())
                .query(Shortage.class)
                .optional()
                .orElseThrow(() -> BusinessRule.notFound("product")));
      }
    }
    if (!shortages.isEmpty()) {
      var first = shortages.getFirst();
      throw BusinessRule.conflict(
              "short_of_stock",
              "Not enough in this warehouse: %s, %d wanted, %d free."
                  .formatted(first.nameEn(), first.wanted(), first.free()))
          .with("shortages", shortages);
    }
  }

  /** What these pieces cost at the moving average. The products stay locked until the end. */
  public List<Valued> costOf(List<Quantity> pieces) {
    Map<Long, Value> values = lockValues(pieces.stream().map(Quantity::productId).toList());
    return pieces.stream()
        .map(q -> {
          Value v = values.getOrDefault(q.productId(), new Value(0, 0, 0));
          if (q.qty() > v.onHand()) {
            throw BusinessRule.conflict(
                "stock_not_negative", "There is not enough of this product in the warehouse.");
          }
          return new Valued(
              q.productId(), q.qty(), MovingAverage.costOf(q.qty(), v.onHand(), v.value()));
        })
        .toList();
  }

  /** Takes the locks that a posting needs before its document gets a number. */
  public void lock(Collection<Long> products) {
    lockValues(products);
  }

  /** Takes the locks of the levels in the right order before reservations are released. */
  public void lockReservations(long warehouseId, Collection<Long> products) {
    lockLevels(warehouseId, products);
  }

  public void receive(
      MoveKind kind,
      long warehouseId,
      String source,
      Long entryId,
      LocalDate date,
      List<Valued> pieces) {
    move(kind, warehouseId, source, entryId, date, pieces, 1);
  }

  public void issue(
      MoveKind kind,
      long warehouseId,
      String source,
      Long entryId,
      LocalDate date,
      List<Valued> pieces) {
    move(kind, warehouseId, source, entryId, date, pieces, -1);
  }

  private void move(
      MoveKind kind,
      long warehouseId,
      String source,
      Long entryId,
      LocalDate date,
      List<Valued> pieces,
      int sign) {
    for (Valued p : pieces.stream().sorted(Comparator.comparingLong(Valued::productId)).toList()) {
      db.sql(
              """
              insert into stock_move
                (product_id, warehouse_id, kind, qty, value, source, entry_id, moved_on, created_at)
              values (:product, :warehouse, :kind, :qty, :value, :source, :entry, :date, :at)
              """)
          .param("product", p.productId())
          .param("warehouse", warehouseId)
          .param("kind", kind.name())
          .param("qty", sign * p.qty())
          .param("value", sign * p.value())
          .param("source", source)
          .param("entry", entryId)
          .param("date", date)
          .param("at", Timestamp.from(clock.now()))
          .update();
    }
  }

  /** What was already on the shelves when the books started. */
  public void open(long warehouseId, LocalDate date, List<Quantity> pieces) {
    List<Valued> valued = new ArrayList<>();
    for (Quantity q : pieces) {
      long price =
          db.sql("select purchase_price from product where id = :id")
              .param("id", q.productId())
              .query(Long.class)
              .single();
      valued.add(new Valued(q.productId(), q.qty(), Money.times(price, q.qty())));
    }
    long total = valued.stream().mapToLong(Valued::value).sum();
    Long entry =
        ledger.post(
            EntryDraft.of(date, "Opening stock")
                .debit(AccountRole.INVENTORY, total)
                .credit(AccountRole.CAPITAL, total));
    receive(MoveKind.OPENING, warehouseId, "OPENING", entry, date, valued);
  }

  Map<Long, Level> lockLevels(long warehouseId, Collection<Long> products) {
    Map<Long, Level> levels = new HashMap<>();
    db.sql(
            """
            select product_id, on_hand, reserved from stock_level
            where warehouse_id = :w and product_id in (:p) order by product_id for update
            """)
        .param("w", warehouseId)
        .param("p", products)
        .query((rs, i) -> levels.put(rs.getLong(1), new Level(rs.getInt(2), rs.getInt(3))))
        .list();
    return levels;
  }

  Map<Long, Value> lockValues(Collection<Long> products) {
    Map<Long, Value> values = new HashMap<>();
    db.sql(
            """
            select product_id, on_hand, value, last_cost from stock_value
            where product_id in (:p) order by product_id for update
            """)
        .param("p", products)
        .query((rs, i) ->
            values.put(rs.getLong(1), new Value(rs.getInt(2), rs.getLong(3), rs.getLong(4))))
        .list();
    return values;
  }
}
