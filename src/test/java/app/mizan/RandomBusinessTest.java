package app.mizan;

import static app.mizan.shared.Role.ACCOUNTANT;
import static app.mizan.shared.Role.BUYER;
import static app.mizan.shared.Role.OWNER;
import static app.mizan.shared.Role.SALES;
import static app.mizan.shared.Role.WAREHOUSE;
import static org.assertj.core.api.Assertions.assertThat;

import app.mizan.shared.Role;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A few hundred steps that nobody planned: part deliveries, wrong bills, returns, counts. Whatever
 * was allowed and whatever was refused, every number has to come out the same in two ways.
 */
@ApiTest
class RandomBusinessTest {
  private static final int STEPS = 150;

  @Autowired Api api;
  @Autowired TestCompany company;
  @Autowired JdbcClient db;

  private Random random;
  private long[] products;
  private long customer;
  private long supplier;

  @ParameterizedTest(name = "seed {0}")
  @ValueSource(longs = {1, 2, 3, 4, 5, 6})
  void theBooksStayLevel(long seed) {
    random = new Random(seed);
    products =
        new long[] {
          company.product(40, 3_33, 5_55),
          company.product(7, 19_99, 31_01),
          company.product(0, 1, 3)
        };
    customer = company.customer(5_000_00);
    supplier = company.supplier();

    int done = 0;
    for (int step = 0; step < STEPS; step++) {
      var answer = step();
      if (answer.isEmpty()) continue;
      assertThat(answer.get().status())
          .as("seed %d, step %d: %s", seed, step, answer.get().body())
          .isNotIn(400, 401, 422)
          .isLessThan(500);
      if (answer.get().status() == 200) done++;
    }
    assertThat(done).as("steps that did something").isGreaterThan(STEPS / 3);

    var checks = api.get(ACCOUNTANT, "/api/reports/checks").ok().body();
    assertThat(checks).allMatch(c -> c.path("level").asBoolean());
    var trial = api.get(ACCOUNTANT, "/api/reports/trial-balance").ok().body();
    assertThat(trial.path("debit").asLong()).isEqualTo(trial.path("credit").asLong());
    for (var quarter : api.get(ACCOUNTANT, "/api/tax/vat-returns").ok().body()) {
      assertThat(quarter.path("agrees").asBoolean()).isTrue();
    }
  }

  private Optional<Api.Answer> step() {
    return switch (random.nextInt(15)) {
      case 0, 1 -> {
        String order =
            send(SALES, "/api/sales/orders", with("customerId", customer, line(25, 0))).number();
        yield Optional.of(send(SALES, "/api/sales/orders/" + order + "/confirm", ""));
      }
      case 2 ->
          any("sales_order where status = 'WAITING' and customer_id = " + customer)
              .map(n ->
                  send(
                      OWNER,
                      "/api/sales/orders/" + n + (random.nextInt(4) == 0 ? "/reject" : "/approve"),
                      reason()));
      case 3, 4 ->
          any("sales_order where status in ('CONFIRMED', 'PARTLY_DELIVERED') and customer_id = "
                  + customer)
              .map(n ->
                  send(
                      WAREHOUSE,
                      "/api/sales/orders/" + n + "/deliver",
                      Map.of("lines", List.of(lineOf("sales_order", n)))));
      case 5 ->
          any("delivery where not invoiced and order_id in (select id from sales_order where customer_id = "
                  + customer
                  + ")")
              .map(n -> send(ACCOUNTANT, "/api/sales/deliveries/" + n + "/invoice", "{}"));
      case 6 ->
          any("invoice where open > 0 and customer_id = " + customer)
              .map(n ->
                  send(
                      ACCOUNTANT,
                      "/api/sales/receipts",
                      Map.of(
                          "customerId",
                          customer,
                          "method",
                          random.nextBoolean() ? "BANK" : "CASH",
                          "invoices",
                          List.of(Map.of("invoice", n, "amount", share("invoice", n))))));
      case 7 ->
          any("invoice where customer_id = " + customer)
              .map(n ->
                  send(
                      ACCOUNTANT,
                      "/api/sales/invoices/" + n + "/credit",
                      Map.of(
                          "reason",
                          "Returned",
                          "restock",
                          random.nextBoolean(),
                          "lines",
                          List.of(lineOf("invoice", n)))));
      case 8 ->
          any("sales_order where status in ('DRAFT', 'WAITING', 'CONFIRMED') and customer_id = "
                  + customer)
              .map(n -> send(SALES, "/api/sales/orders/" + n + "/cancel", reason()));
      case 9 -> {
        String order =
            send(BUYER, "/api/purchasing/orders", with("supplierId", supplier, line(60, 0)))
                .number();
        yield Optional.of(send(ACCOUNTANT, "/api/purchasing/orders/" + order + "/approve", ""));
      }
      case 10 ->
          any("purchase_order where status in ('APPROVED', 'PARTLY_RECEIVED') and supplier_id = "
                  + supplier)
              .map(n ->
                  send(
                      WAREHOUSE,
                      "/api/purchasing/orders/" + n + "/receive",
                      Map.of("lines", List.of(lineOf("purchase_order", n)))));
      case 11 ->
          any("purchase_order where status in ('PARTLY_RECEIVED', 'RECEIVED') and supplier_id = "
                  + supplier)
              .map(n ->
                  send(
                      ACCOUNTANT,
                      "/api/purchasing/orders/" + n + "/bill",
                      Map.of(
                          "reference",
                          "R" + random.nextInt(1_000_000),
                          "lines",
                          List.of(lineOf("purchase_order", n)))));
      case 12 ->
          any("bill where status = 'HELD' and supplier_id = " + supplier)
              .map(n ->
                  send(
                      ACCOUNTANT,
                      "/api/purchasing/bills/"
                          + n
                          + List.of("/match", "/accept", "/reject").get(random.nextInt(3)),
                      reason()));
      case 13 ->
          any("bill where open > 0 and status = 'POSTED' and supplier_id = " + supplier)
              .map(n ->
                  send(
                      ACCOUNTANT,
                      "/api/purchasing/payments",
                      Map.of(
                          "supplierId",
                          supplier,
                          "method",
                          "BANK",
                          "bills",
                          List.of(Map.of("bill", n, "amount", share("bill", n))))));
      default -> Optional.of(random.nextBoolean() ? moved() : counted());
    };
  }

  private Api.Answer moved() {
    boolean out = random.nextBoolean();
    return send(
        WAREHOUSE,
        "/api/stock/transfers",
        Map.of(
            "fromId",
            out ? company.quoz : company.sajaa,
            "toId",
            out ? company.sajaa : company.quoz,
            "lines",
            List.of(line(9, 0))));
  }

  private Api.Answer counted() {
    long product = products[random.nextInt(products.length)];
    int onHand =
        db.sql(
                "select coalesce(sum(on_hand), 0)::int from stock_level where product_id = :p and warehouse_id = :w")
            .param("p", product)
            .param("w", company.quoz)
            .query(Integer.class)
            .single();
    int found = Math.max(0, onHand + random.nextInt(9) - 4);
    return send(
        WAREHOUSE,
        "/api/stock/counts",
        Map.of(
            "warehouseId",
            company.quoz,
            "lines",
            List.of(Map.of("productId", product, "counted", found))));
  }

  private Api.Answer send(Role role, String path, Object body) {
    return api.post(role, path, body);
  }

  private Map<String, Object> with(String party, long id, Map<String, Object> line) {
    return Map.of(party, id, "warehouseId", company.quoz, "lines", List.of(line));
  }

  private Map<String, Object> line(int most, long price) {
    return Map.of(
        "productId",
        products[random.nextInt(products.length)],
        "qty",
        1 + random.nextInt(most),
        "unitPrice",
        price > 0 ? price : 1 + random.nextInt(60_00));
  }

  /**
   * Some pieces of the first line, sometimes more than there are, now and then at another price.
   */
  private Map<String, Object> lineOf(String document, String number) {
    record Line(long productId, int qty, long unitPrice) {}
    var line =
        db.sql(
                "select l.product_id, l.qty, l.unit_price from %1$s_line l join %1$s d on d.id = l.%2$s where d.number = :n limit 1"
                    .formatted(document, parentOf(document)))
            .param("n", number)
            .query(Line.class)
            .single();
    int qty = 1 + random.nextInt(line.qty() + 1);
    long price = random.nextInt(4) == 0 ? line.unitPrice() + random.nextInt(200) : line.unitPrice();
    return Map.of("productId", line.productId(), "qty", qty, "unitPrice", price);
  }

  private static String parentOf(String document) {
    return document.equals("invoice") ? "invoice_id" : "order_id";
  }

  /** All that is open, or a part of it. */
  private long share(String table, String number) {
    long open =
        db.sql("select open from " + table + " where number = :n")
            .param("n", number)
            .query(Long.class)
            .single();
    return random.nextBoolean() ? open : 1 + random.nextLong(open);
  }

  private Optional<String> any(String where) {
    var numbers =
        db.sql("select number from " + where + " order by number").query(String.class).list();
    return numbers.isEmpty()
        ? Optional.empty()
        : Optional.of(numbers.get(random.nextInt(numbers.size())));
  }

  private static Map<String, Object> reason() {
    return Map.of("reason", "Test");
  }
}
