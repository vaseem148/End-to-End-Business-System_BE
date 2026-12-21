package app.mizan;

import static app.mizan.shared.Role.ACCOUNTANT;
import static app.mizan.shared.Role.BUYER;
import static app.mizan.shared.Role.OWNER;
import static app.mizan.shared.Role.SALES;
import static app.mizan.shared.Role.WAREHOUSE;
import static org.assertj.core.api.Assertions.assertThat;

import app.mizan.sales.Invoices;
import app.mizan.sales.Orders;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.PricedLine;
import app.mizan.shared.Role;
import app.mizan.stock.PieceCount;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** The pages that work something out: what to order, what will be in the bank, who pays late. */
@ApiTest
class InsightTest {
  @Autowired Api api;
  @Autowired TestCompany company;
  @Autowired Orders orders;
  @Autowired Invoices invoices;
  @Autowired BusinessClock clock;

  @Test
  void theSuggestionCountsWhatIsPromisedAndWhatIsOnItsWay() {
    long product = company.product(20, 10_00, 20_00);
    var article =
        Map.ofEntries(
            Map.entry("sku", "LOW-1"),
            Map.entry("nameEn", "Low"),
            Map.entry("nameAr", "منخفض"),
            Map.entry("category", "TOOLS"),
            Map.entry("unit", "BOX"),
            Map.entry("salePrice", 20_00),
            Map.entry("purchasePrice", 10_00),
            Map.entry("reorderPoint", 15),
            Map.entry("reorderQty", 12));
    api.put(BUYER, "/api/stock/products/" + product, article).ok();
    assertThat(suggestion(product)).isNull();

    // Six are promised: 14 are free, one below the point, so one pack of twelve.
    confirmed(product, 6);
    assertThat(suggestion(product).path("free").asInt()).isEqualTo(14);
    assertThat(suggestion(product).path("suggested").asInt()).isEqualTo(12);
    assertThat(suggestion(product).path("amount").asLong()).isEqualTo(120_00);
    // Fourteen more: nothing is free, and two packs lift it above fifteen.
    confirmed(product, 14);
    assertThat(suggestion(product).path("suggested").asInt()).isEqualTo(24);

    // What is ordered already is not suggested again.
    purchase(OWNER, product, 24, 10_00, ACCOUNTANT);
    assertThat(suggestion(product)).isNull();
  }

  @Test
  void everybodyApprovesUpToTheirOwnLimit() {
    long product = company.product(0, 10_00, 20_00);
    // 5 % VAT is part of the limit: 4,800 dirhams are 5,040 with it.
    String above = purchase(OWNER, product, 480, 10_00, null);
    api.post(BUYER, "/api/purchasing/orders/" + above + "/approve", "").refused(403, "above_limit");
    api.post(WAREHOUSE, "/api/purchasing/orders/" + above + "/approve", "")
        .refused(403, "above_limit");
    api.post(ACCOUNTANT, "/api/purchasing/orders/" + above + "/approve", "").ok();
    purchase(OWNER, product, 470, 10_00, BUYER);
    String large = purchase(BUYER, product, 2_400, 10_00, null);
    api.post(ACCOUNTANT, "/api/purchasing/orders/" + large + "/approve", "")
        .refused(403, "above_limit");
    api.post(OWNER, "/api/purchasing/orders/" + large + "/approve", "").ok();
  }

  @Test
  void theForecastStartsAtTheBankAndAddsUpWeekByWeek() {
    var before = dashboard(ACCOUNTANT).path("cash");
    company.product(0, 10_00, 20_00);
    String invoice = invoiced(company.customer(100_000_00), 0);
    var cash = dashboard(ACCOUNTANT).path("cash");

    long balance = cash.path("bank").asLong() + cash.path("cash").asLong();
    for (var week : cash.path("weeks")) {
      balance += week.path("in").asLong() - week.path("out").asLong();
      assertThat(week.path("balance").asLong()).isEqualTo(balance);
    }
    // The new invoice of 2,100 dirhams is due in thirty days, and expected in one of the ten weeks.
    assertThat(sum(cash, "in") - sum(before, "in")).as(invoice).isEqualTo(2_100_00);
    long lowest = Long.MAX_VALUE;
    for (var week : cash.path("weeks")) lowest = Math.min(lowest, week.path("balance").asLong());
    assertThat(cash.path("lowest").asLong()).isEqualTo(lowest);
  }

  @Test
  void theDashboardShowsMoneyAndTasksOnlyToThoseWhoAreConcerned() {
    long product = company.product(0, 10_00, 20_00);
    String mine = purchase(BUYER, product, 10, 10_00, null);
    assertThat(dashboard(BUYER).has("cash")).isFalse();
    assertThat(waiting(BUYER, "approve_purchase")).doesNotContain(mine);
    assertThat(waiting(ACCOUNTANT, "approve_purchase")).contains(mine);
    assertThat(dashboard(WAREHOUSE).path("checks")).isEmpty();
  }

  @Test
  void anOldInvoiceMovesFromColumnToColumn() {
    long customer = company.customer(100_000_00);
    // Due after thirty days: one is ten days late, the other seventy.
    invoiced(customer, 40);
    invoiced(customer, 100);
    invoiced(customer, 0);
    var parties = api.get(ACCOUNTANT, "/api/reports/receivables").ok().body().path("parties");
    var row =
        parties
            .valueStream()
            .filter(p -> p.path("id").asLong() == customer)
            .findFirst()
            .orElseThrow();
    assertThat(row.path("notDue").asLong()).isEqualTo(2_100_00);
    assertThat(row.path("upTo30").asLong()).isEqualTo(2_100_00);
    assertThat(row.path("upTo60").asLong()).isZero();
    assertThat(row.path("upTo90").asLong()).isEqualTo(2_100_00);
    assertThat(row.path("total").asLong()).isEqualTo(3 * 2_100_00);
    assertThat(row.path("documents").path(0).path("daysLate").asInt()).isEqualTo(70);
  }

  /**
   * Sells for 2,000 dirhams and VAT, as many days ago as asked. The real services run on that day.
   */
  private String invoiced(long customer, int daysAgo) {
    LocalDate day = company.today.minusDays(daysAgo);
    long product = company.product(100, 10_00, 20_00);
    return on(
        day,
        () -> {
          var line = new PricedLine.LineInput(product, 100, 20_00);
          String order =
              company.as(
                  SALES,
                  () ->
                      orders.create(
                          new Orders.CreateOrder(
                              customer, company.quoz, null, null, List.of(line))));
          company.as(SALES, () -> orders.confirm(order));
          var goods = new Orders.Deliver(day, null, List.of(new PieceCount(product, 100)));
          String delivery = company.as(WAREHOUSE, () -> orders.deliver(order, goods));
          return company.as(
              ACCOUNTANT, () -> invoices.invoice(delivery, new Invoices.InvoiceDelivery(day)));
        });
  }

  private <T> T on(LocalDate day, Supplier<T> work) {
    return clock.at(day.atTime(LocalTime.NOON).atZone(BusinessClock.UAE).toInstant(), work::get);
  }

  private void confirmed(long product, int qty) {
    var order =
        Map.of(
            "customerId",
            company.customer(100_000_00),
            "warehouseId",
            company.quoz,
            "lines",
            List.of(line(product, qty, 20_00)));
    String number = api.post(SALES, "/api/sales/orders", order).number();
    api.post(SALES, "/api/sales/orders/" + number + "/confirm", "").ok();
  }

  private String purchase(Role by, long product, int qty, long price, Role approvedBy) {
    var order =
        Map.of(
            "supplierId",
            company.supplier(),
            "warehouseId",
            company.quoz,
            "lines",
            List.of(line(product, qty, price)));
    String number = api.post(by, "/api/purchasing/orders", order).number();
    if (approvedBy != null)
      api.post(approvedBy, "/api/purchasing/orders/" + number + "/approve", "").ok();
    return number;
  }

  private JsonNode suggestion(long product) {
    return api.get(BUYER, "/api/stock/low")
        .ok()
        .body()
        .valueStream()
        .filter(s -> s.path("product").path("id").asLong() == product)
        .findFirst()
        .orElse(null);
  }

  private JsonNode dashboard(Role role) {
    return api.get(role, "/api/dashboard").ok().body();
  }

  private String waiting(Role role, String code) {
    return dashboard(role)
        .path("waiting")
        .valueStream()
        .filter(t -> t.path("code").asString().equals(code))
        .toList()
        .toString();
  }

  private static long sum(JsonNode cash, String side) {
    long sum = 0;
    for (var week : cash.path("weeks")) sum += week.path(side).asLong();
    return sum;
  }

  private static Map<String, Object> line(long product, int qty, long price) {
    return Map.of("productId", product, "qty", qty, "unitPrice", price);
  }
}
