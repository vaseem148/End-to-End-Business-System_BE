package app.mizan.stock;

import app.mizan.ledger.AccountRole;
import app.mizan.ledger.EntryDraft;
import app.mizan.ledger.Ledger;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Dates;
import app.mizan.shared.Money;
import app.mizan.shared.Unique;
import jakarta.persistence.EntityManager;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Moving goods between warehouses, and counting them. */
@Service
public class Warehousing {
  private final EntityManager entities;
  private final Stock stock;
  private final Ledger ledger;
  private final BusinessClock clock;

  Warehousing(EntityManager entities, Stock stock, Ledger ledger, BusinessClock clock) {
    this.entities = entities;
    this.stock = stock;
    this.ledger = ledger;
    this.clock = clock;
  }

  public record Transfer(
      @NotNull Long fromId,
      @NotNull Long toId,
      @Nullable LocalDate date,
      @Size(max = 500) @Nullable String note,
      @NotEmpty @Size(max = 100) List<@Valid PieceCount> lines) {}

  @Transactional
  public String transfer(Transfer command) {
    if (command.fromId().equals(command.toId())) {
      throw BusinessRule.invalid("same_warehouse", "Choose two different warehouses.");
    }
    Unique.require(command.lines(), PieceCount::productId);
    LocalDate date = Dates.postingDate(command.date(), clock);
    stock.requireWarehouse(command.toId());
    var pieces =
        command.lines().stream().map(l -> new Stock.Quantity(l.productId(), l.qty())).toList();
    stock.lock(pieces.stream().map(Stock.Quantity::productId).toList());
    stock.requireFree(command.fromId(), pieces);

    var document = new StockTransfer(command, date, clock);
    entities.persist(document);
    entities.flush();
    // The company owns the goods before and after, so nothing goes to the ledger. In comes first:
    // otherwise a product could for a moment have a value but no pieces.
    var unvalued = pieces.stream().map(p -> new Stock.Valued(p.productId(), p.qty(), 0)).toList();
    var kind = Stock.MoveKind.TRANSFER;
    stock.receive(kind, command.toId(), document.number(), null, date, unvalued);
    stock.issue(kind, command.fromId(), document.number(), null, date, unvalued);
    return document.number();
  }

  public record Counted(@NotNull Long productId, @PositiveOrZero @Max(1_000_000) int counted) {}

  public record Count(
      @NotNull Long warehouseId,
      @Nullable LocalDate date,
      @Size(max = 500) @Nullable String note,
      @NotEmpty @Size(max = 200) List<@Valid Counted> lines) {}

  /** Makes the books say what lies on the shelf. The difference is an expense, or an income. */
  @Transactional
  public String count(Count command) {
    Unique.require(command.lines(), Counted::productId);
    LocalDate date = Dates.postingDate(command.date(), clock);
    stock.requireWarehouse(command.warehouseId());
    var ids = command.lines().stream().map(Counted::productId).toList();
    var values = stock.lockValues(ids);
    var levels = stock.lockLevels(command.warehouseId(), ids);

    var document = new StockCount(command.warehouseId(), command.note(), date, clock);
    List<Stock.Valued> more = new ArrayList<>();
    List<Stock.Valued> less = new ArrayList<>();
    for (var line : command.lines()) {
      var level = levels.getOrDefault(line.productId(), new Stock.Level(0, 0));
      if (line.counted() < level.reserved()) {
        throw BusinessRule.conflict(
                "count_below_reserved",
                "%d pieces are promised to customers, but only %d were counted."
                    .formatted(level.reserved(), line.counted()))
            .with("reserved", level.reserved())
            .with("counted", line.counted());
      }
      var value = values.getOrDefault(line.productId(), new Stock.Value(0, 0, 0));
      int diff = line.counted() - level.onHand();
      long worth = 0;
      if (diff < 0) {
        worth = -MovingAverage.costOf(-diff, value.onHand(), value.value());
        less.add(new Stock.Valued(line.productId(), -diff, -worth));
      } else if (diff > 0) {
        worth =
            value.onHand() > 0
                ? Money.share(value.value(), diff, value.onHand())
                : Money.times(value.lastCost(), diff);
        more.add(new Stock.Valued(line.productId(), diff, worth));
      }
      document.add(line.productId(), level.onHand(), line.counted(), worth);
    }
    entities.persist(document);
    entities.flush();
    // Gains and losses are posted separately: a found pallet must not hide a missing one.
    long gained = more.stream().mapToLong(Stock.Valued::value).sum();
    long lost = less.stream().mapToLong(Stock.Valued::value).sum();
    Long entry =
        ledger.post(
            EntryDraft.of(date, "Stock count " + document.number())
                .source(document.number())
                .debit(AccountRole.INVENTORY, gained)
                .debit(AccountRole.STOCK_DIFFERENCE, lost)
                .credit(AccountRole.STOCK_DIFFERENCE, gained)
                .credit(AccountRole.INVENTORY, lost));
    var kind = Stock.MoveKind.COUNT;
    stock.receive(kind, command.warehouseId(), document.number(), entry, date, more);
    stock.issue(kind, command.warehouseId(), document.number(), entry, date, less);
    return document.number();
  }
}
