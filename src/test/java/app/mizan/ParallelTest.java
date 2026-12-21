package app.mizan;

import static app.mizan.shared.Role.ACCOUNTANT;
import static app.mizan.shared.Role.BUYER;
import static app.mizan.shared.Role.OWNER;
import static app.mizan.shared.Role.SALES;
import static app.mizan.shared.Role.WAREHOUSE;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Many people press the same button in the same moment, each on a connection of their own. */
@ApiTest
class ParallelTest {
  @Autowired Api api;
  @Autowired TestCompany company;
  @Autowired JdbcClient db;

  @AfterEach
  void nothingIsOutOfBalance() {
    var checks = api.get(ACCOUNTANT, "/api/reports/checks").ok().body();
    assertThat(checks).hasSize(9).allMatch(c -> c.path("level").asBoolean());
  }

  @Test
  void fortyOrdersForTheLastTenPieces() throws Exception {
    long product = company.product(10, 10_00, 20_00);
    List<String> orders = new ArrayList<>();
    for (int n = 0; n < 40; n++) orders.add(order(company.customer(10_000_00), product, 1));

    var answers =
        atOnce(
            40, n -> () -> api.post(SALES, "/api/sales/orders/" + orders.get(n) + "/confirm", ""));

    assertThat(answers).containsOnly(Map.entry("200", 10L), Map.entry("409 short_of_stock", 30L));
    assertThat(level(product)).isEqualTo("10 on hand, 10 reserved");
  }

  @Test
  void ordersWithTheSameGoodsInAnotherSequenceDoNotBlockEachOther() throws Exception {
    long a = company.product(100, 10_00, 20_00);
    long b = company.product(100, 10_00, 20_00);
    List<String> orders = new ArrayList<>();
    for (int n = 0; n < 20; n++) {
      var lines = List.of(line(n % 2 == 0 ? a : b, 1), line(n % 2 == 0 ? b : a, 1));
      orders.add(
          api.post(
                  SALES,
                  "/api/sales/orders",
                  Map.of(
                      "customerId",
                      company.customer(10_000_00),
                      "warehouseId",
                      company.quoz,
                      "lines",
                      lines))
              .number());
    }
    var confirmed =
        atOnce(
            20, n -> () -> api.post(SALES, "/api/sales/orders/" + orders.get(n) + "/confirm", ""));
    assertThat(confirmed).containsOnly(Map.entry("200", 20L));
    var delivered =
        atOnce(
            20,
            n ->
                () ->
                    api.post(
                        WAREHOUSE,
                        "/api/sales/orders/" + orders.get(n) + "/deliver",
                        Map.of(
                            "lines",
                            List.of(line(n % 2 == 0 ? a : b, 1), line(n % 2 == 0 ? b : a, 1)))));
    assertThat(delivered).containsOnly(Map.entry("200", 20L));
    assertThat(level(a)).isEqualTo("80 on hand, 0 reserved");
  }

  @Test
  void oneDeliveryGetsOneInvoiceAndOneInvoiceIsPaidOnce() throws Exception {
    long product = company.product(10, 10_00, 20_00);
    long customer = company.customer(10_000_00);
    String order = order(customer, product, 10);
    api.post(SALES, "/api/sales/orders/" + order + "/confirm", "").ok();
    var goods = Map.of("lines", List.of(line(product, 10)));
    var deliveries =
        atOnce(
            12, n -> () -> api.post(WAREHOUSE, "/api/sales/orders/" + order + "/deliver", goods));
    assertThat(deliveries.get("200")).isEqualTo(1);
    String delivery =
        numberOf(
            "delivery where order_id = (select id from sales_order where number = '"
                + order
                + "')");

    var invoices =
        atOnce(
            12,
            n ->
                () -> api.post(ACCOUNTANT, "/api/sales/deliveries/" + delivery + "/invoice", "{}"));
    assertThat(invoices.get("200")).isEqualTo(1);
    String invoice = numberOf("invoice where customer_id = " + customer);

    var receipt =
        Map.of(
            "customerId",
            customer,
            "method",
            "BANK",
            "invoices",
            List.of(Map.of("invoice", invoice, "amount", 210_00)));
    var receipts = atOnce(12, n -> () -> api.post(ACCOUNTANT, "/api/sales/receipts", receipt));
    assertThat(receipts.get("200")).isEqualTo(1);
    assertThat(
            db.sql("select open from invoice where number = :n")
                .param("n", invoice)
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void theSameBillFromTwoDesksIsEnteredOnce() throws Exception {
    long product = company.product(0, 10_00, 20_00);
    String order =
        api.post(
                BUYER,
                "/api/purchasing/orders",
                Map.of(
                    "supplierId",
                    company.supplier(),
                    "warehouseId",
                    company.quoz,
                    "lines",
                    List.of(line(product, 100))))
            .number();
    api.post(OWNER, "/api/purchasing/orders/" + order + "/approve", "").ok();
    var arrived =
        atOnce(
            10,
            n ->
                () ->
                    api.post(
                        WAREHOUSE,
                        "/api/purchasing/orders/" + order + "/receive",
                        Map.of("lines", List.of(line(product, 30)))));
    // Three times thirty of a hundred fit, whoever comes first.
    assertThat(arrived.get("200")).isEqualTo(3);

    var bill = Map.of("reference", "TWICE-1", "lines", List.of(line(product, 10)));
    var bills =
        atOnce(
            10, n -> () -> api.post(ACCOUNTANT, "/api/purchasing/orders/" + order + "/bill", bill));
    assertThat(bills.get("200")).isEqualTo(1);
  }

  @Test
  void numbersHaveNoGapsAlthoughEveryThirdOneFails() throws Exception {
    int before = last("JE");
    var answers =
        atOnce(
            60,
            n ->
                () ->
                    api.post(
                        ACCOUNTANT,
                        "/api/ledger/journals" + (n % 3 == 0 ? "?preview=true" : ""),
                        Map.of(
                            "memo",
                            "Test " + n,
                            "lines",
                            List.of(
                                Map.of("account", "6200", "debit", 1_00, "credit", 0),
                                Map.of("account", "1110", "debit", 0, "credit", 1_00)))));
    assertThat(answers).containsOnly(Map.entry("200", 60L));
    assertThat(last("JE")).isEqualTo(before + 40);
    var gaps =
        db.sql(
                """
                select number from (
                  select number, split_part(number, '-', 3)::int as n,
                         lag(split_part(number, '-', 3)::int, 1, 0) over (partition by split_part(number, '-', 2)
                           order by split_part(number, '-', 3)::int) as before
                  from journal_entry) x
                where n <> before + 1
                """)
            .query(String.class)
            .list();
    assertThat(gaps).isEmpty();
  }

  @Test
  void goodsComeAndGoWhileTheyAreCounted() throws Exception {
    long product = company.product(200, 7_77, 20_00);
    Map<String, Object> away =
        Map.of("fromId", company.quoz, "toId", company.sajaa, "lines", List.of(line(product, 3)));
    Map<String, Object> back =
        Map.of("fromId", company.sajaa, "toId", company.quoz, "lines", List.of(line(product, 1)));
    var answers =
        atOnce(
            40,
            n ->
                () ->
                    switch (n % 4) {
                      case 0 -> api.post(WAREHOUSE, "/api/stock/transfers", back);
                      case 1 ->
                          api.post(
                              WAREHOUSE,
                              "/api/stock/counts",
                              Map.of(
                                  "warehouseId",
                                  company.quoz,
                                  "lines",
                                  List.of(Map.of("productId", product, "counted", 150 + n))));
                      default -> api.post(WAREHOUSE, "/api/stock/transfers", away);
                    });
    assertThat(answers.keySet()).isSubsetOf("200", "409 short_of_stock");
    assertThat(answers.get("200")).isGreaterThanOrEqualTo(30);
  }

  /** Starts them all together and counts the answers: "200" or "409 short_of_stock". */
  private static Map<String, Long> atOnce(int people, IntFunction<Callable<Api.Answer>> action)
      throws Exception {
    var start = new CountDownLatch(1);
    try (var threads = Executors.newFixedThreadPool(people)) {
      var running = new ArrayList<java.util.concurrent.Future<Api.Answer>>();
      for (int n = 0; n < people; n++) {
        var work = action.apply(n);
        running.add(
            threads.submit(() -> {
              start.await();
              return work.call();
            }));
      }
      start.countDown();
      List<String> answers = new ArrayList<>();
      for (var each : running) {
        var answer = each.get();
        answers.add((answer.status() + " " + answer.code()).strip());
      }
      return answers.stream().collect(Collectors.groupingBy(a -> a, Collectors.counting()));
    }
  }

  private String order(long customer, long product, int qty) {
    return api.post(
            SALES,
            "/api/sales/orders",
            Map.of(
                "customerId",
                customer,
                "warehouseId",
                company.quoz,
                "lines",
                List.of(line(product, qty))))
        .number();
  }

  private static Map<String, Object> line(long product, int qty) {
    return Map.of("productId", product, "qty", qty, "unitPrice", 20_00);
  }

  private String numberOf(String table) {
    return db.sql("select number from " + table).query(String.class).single();
  }

  private int last(String prefix) {
    return db.sql("select last from number_series where prefix = :p and year = :y")
        .param("p", prefix)
        .param("y", company.today.getYear())
        .query(Integer.class)
        .single();
  }

  private String level(long product) {
    return db.sql(
            "select on_hand || ' on hand, ' || reserved || ' reserved' from stock_level where product_id = :p and warehouse_id = :w")
        .param("p", product)
        .param("w", company.quoz)
        .query(String.class)
        .single();
  }
}
