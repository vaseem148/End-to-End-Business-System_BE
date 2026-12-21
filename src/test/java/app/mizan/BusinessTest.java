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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** One order, one purchase and one pallet at a time, down to the entries in the ledger. */
@ApiTest
class BusinessTest {
  @Autowired Api api;
  @Autowired TestCompany company;
  @Autowired JdbcClient db;

  @AfterEach
  void everyNumberHasASecondWayToIt() {
    var checks = api.get(ACCOUNTANT, "/api/reports/checks").ok().body();
    assertThat(checks).hasSize(9).allMatch(c -> c.path("level").asBoolean());
  }

  @Test
  void aSaleFromTheOfferToTheMoney() {
    long product = company.product(10, 60_00, 100_00);
    long customer = company.customer(50_000_00);
    String offer =
        api.post(SALES, "/api/sales/quotations", order(customer, line(product, 4, 99_99))).number();
    String order = api.post(SALES, "/api/sales/quotations/" + offer + "/accept", "").number();
    api.post(SALES, "/api/sales/orders/" + order + "/confirm", "").ok();
    assertThat(stock(product)).isEqualTo("10 on hand, 4 reserved");

    var delivery =
        api.post(
            WAREHOUSE,
            "/api/sales/orders/" + order + "/deliver",
            Map.of("lines", List.of(pieces(product, 4))));
    assertThat(entry(delivery)).containsExactly("5100 +24000", "1300 -24000");
    assertThat(stock(product)).isEqualTo("6 on hand, 0 reserved");

    // 4 x 99.99 = 399.96, and 5 % of that is 19.998: one line, one rounding.
    var invoice =
        api.post(ACCOUNTANT, "/api/sales/deliveries/" + delivery.number() + "/invoice", "{}");
    assertThat(entry(invoice)).containsExactly("1200 +41996", "4100 -39996", "2200 -2000");
    api.post(ACCOUNTANT, "/api/sales/deliveries/" + delivery.number() + "/invoice", "{}")
        .refused(409, "already_invoiced");

    api.post(ACCOUNTANT, "/api/sales/receipts", receipt(customer, invoice.number(), 41997))
        .refused(409, "not_overpaid");
    var part =
        api.post(ACCOUNTANT, "/api/sales/receipts", receipt(customer, invoice.number(), 20000));
    assertThat(entry(part)).containsExactly("1110 +20000", "1200 -20000");
    assertThat(document(invoice.number())).isEqualTo("PARTLY_PAID, 21996 open");
    api.post(ACCOUNTANT, "/api/sales/receipts", receipt(customer, invoice.number(), 21996)).ok();
    assertThat(document(invoice.number())).isEqualTo("PAID, 0 open");
  }

  @Test
  void aCreditNoteBringsBackGoodsAndMoney() {
    long product = company.product(3, 33_33, 50_00);
    long customer = company.customer(50_000_00);
    String invoice = invoiced(customer, product, 3, 50_00);
    api.post(ACCOUNTANT, "/api/sales/receipts", receipt(customer, invoice, 100_00)).ok();

    // 157.50 minus the 100.00 that were paid leave 57.50 open. Two pieces are worth 105.00.
    var body = Map.of("reason", "Damaged", "restock", true, "lines", List.of(pieces(product, 2)));
    var note = api.post(ACCOUNTANT, "/api/sales/invoices/" + invoice + "/credit", body);
    assertThat(entry(note))
        .containsExactly(
            "4190 +10000", "2200 +500", "1300 +6666", "1200 -5750", "1110 -4750", "5100 -6666");
    assertThat(stock(product)).isEqualTo("2 on hand, 0 reserved");
    assertThat(document(invoice)).isEqualTo("PAID, 0 open");
    api.post(ACCOUNTANT, "/api/sales/invoices/" + invoice + "/credit", body)
        .refused(409, "not_credited_twice");
  }

  @Test
  void nobodyPromisesTheSamePiecesTwice() {
    long product = company.product(5, 10_00, 20_00);
    long customer = company.customer(50_000_00);
    String first =
        api.post(SALES, "/api/sales/orders", order(customer, line(product, 4, 20_00))).number();
    String second =
        api.post(SALES, "/api/sales/orders", order(customer, line(product, 2, 20_00))).number();
    api.post(SALES, "/api/sales/orders/" + first + "/confirm", "").ok();
    var refused =
        api.post(SALES, "/api/sales/orders/" + second + "/confirm", "")
            .refused(409, "short_of_stock");
    var shortage = refused.body().path("values").path("shortages").path(0);
    assertThat(shortage.path("free").asInt()).isEqualTo(1);
    // Nor does a transfer take them away.
    api.post(WAREHOUSE, "/api/stock/transfers", transfer(product, 2))
        .refused(409, "short_of_stock");
    api.post(
            SALES, "/api/sales/orders/" + first + "/cancel", Map.of("reason", "Changed their mind"))
        .ok();
    api.post(SALES, "/api/sales/orders/" + second + "/confirm", "").ok();
  }

  @Test
  void aboveTheCreditLimitSomebodyElseHasToAgree() {
    long product = company.product(1000, 100_00, 300_00);
    long customer = company.customer(1_000_00);
    String small =
        api.post(OWNER, "/api/sales/orders", order(customer, line(product, 4, 300_00))).number();
    api.post(OWNER, "/api/sales/orders/" + small + "/confirm", "").ok();
    assertThat(document(small)).startsWith("WAITING");
    api.post(OWNER, "/api/sales/orders/" + small + "/approve", "").refused(403, "four_eyes");
    api.post(ACCOUNTANT, "/api/sales/orders/" + small + "/approve", "").ok();
    assertThat(document(small)).startsWith("CONFIRMED");

    // 100 x 300 dirhams and VAT are 31,500: too much for the accountant.
    String large =
        api.post(SALES, "/api/sales/orders", order(customer, line(product, 100, 300_00))).number();
    api.post(SALES, "/api/sales/orders/" + large + "/confirm", "").ok();
    api.post(ACCOUNTANT, "/api/sales/orders/" + large + "/approve", "").refused(403, "above_limit");
    api.post(OWNER, "/api/sales/orders/" + large + "/approve", "").ok();
  }

  @Test
  void aCustomerAbroadPaysNoVat() {
    long product = company.product(10, 10_00, 20_00);
    String invoice = invoiced(company.customerAbroad(), product, 10, 20_00);
    var document = api.get(ACCOUNTANT, "/api/documents/" + invoice).ok().body();
    assertThat(document.path("vat").asLong()).isZero();
    assertThat(document.path("total").asLong()).isEqualTo(200_00);
  }

  @Test
  void aPurchaseWithABillThatDoesNotFit() {
    long product = company.product(0, 40_00, 80_00);
    long supplier = company.supplier();
    String order =
        api.post(BUYER, "/api/purchasing/orders", purchase(supplier, line(product, 10, 40_00)))
            .number();
    var goods = Map.of("lines", List.of(pieces(product, 8)));
    api.post(WAREHOUSE, "/api/purchasing/orders/" + order + "/receive", goods)
        .refused(409, "wrong_status");
    api.post(BUYER, "/api/purchasing/orders/" + order + "/approve", "").refused(403, "four_eyes");
    api.post(ACCOUNTANT, "/api/purchasing/orders/" + order + "/approve", "").ok();
    var receipt = api.post(WAREHOUSE, "/api/purchasing/orders/" + order + "/receive", goods);
    assertThat(entry(receipt)).containsExactly("1300 +32000", "2150 -32000");
    api.post(
            WAREHOUSE,
            "/api/purchasing/orders/" + order + "/receive",
            Map.of("lines", List.of(pieces(product, 3))))
        .refused(409, "more_than_ordered");

    // Ten are billed, eight came, and each is two dirhams dearer than agreed.
    var bill =
        api.post(
            ACCOUNTANT,
            "/api/purchasing/orders/" + order + "/bill",
            bill("S-1", line(product, 10, 42_00)));
    assertThat(entry(bill)).isEmpty();
    var held = api.get(ACCOUNTANT, "/api/documents/" + bill.number()).ok().body();
    assertThat(held.path("status").asString()).isEqualTo("HELD");
    assertThat(held.path("differences"))
        .extracting(d -> d.path("reason").asString())
        .containsExactly("QUANTITY", "PRICE");
    var why = Map.of("reason", "Agreed on the phone");
    api.post(ACCOUNTANT, "/api/purchasing/bills/" + bill.number() + "/accept", why)
        .refused(409, "not_billed_before_received");
    api.post(
            ACCOUNTANT,
            "/api/purchasing/orders/" + order + "/bill",
            bill("s-1 ", line(product, 1, 40_00)))
        .refused(409, "bill_entered_once");

    api.post(
            WAREHOUSE,
            "/api/purchasing/orders/" + order + "/receive",
            Map.of("lines", List.of(pieces(product, 2))))
        .ok();
    var accepted = api.post(ACCOUNTANT, "/api/purchasing/bills/" + bill.number() + "/accept", why);
    assertThat(entry(accepted))
        .containsExactly("2150 +40000", "5150 +2000", "1400 +2100", "2100 -44100");

    var tooMuch = payment(supplier, bill.number(), 44101);
    api.post(ACCOUNTANT, "/api/purchasing/payments", tooMuch).refused(409, "bill_not_overpaid");
    var paid =
        api.post(ACCOUNTANT, "/api/purchasing/payments", payment(supplier, bill.number(), 44100));
    assertThat(entry(paid)).containsExactly("2100 +44100", "1110 -44100");
  }

  @Test
  void stockMovesAndIsCounted() {
    long product = company.product(3, 33_33, 50_00);
    var transfer = api.post(WAREHOUSE, "/api/stock/transfers", transfer(product, 1));
    assertThat(entry(transfer)).isEmpty();
    assertThat(stock(product)).isEqualTo("3 on hand, 0 reserved");

    var count =
        Map.of(
            "warehouseId",
            company.quoz,
            "lines",
            List.of(Map.of("productId", product, "counted", 1)));
    var counted = api.post(WAREHOUSE, "/api/stock/counts", count);
    assertThat(entry(counted)).containsExactly("5200 +3333", "1300 -3333");
    assertThat(stock(product)).isEqualTo("2 on hand, 0 reserved");
  }

  @Test
  void aPreviewShowsTheRealEntriesAndLeavesNothingBehind() {
    long product = company.product(10, 60_00, 100_00);
    long customer = company.customer(50_000_00);
    String order =
        api.post(SALES, "/api/sales/orders", order(customer, line(product, 4, 100_00))).number();
    api.post(SALES, "/api/sales/orders/" + order + "/confirm", "").ok();
    String before = everything();

    var command = Map.of("lines", List.of(pieces(product, 4)));
    var preview =
        api.post(WAREHOUSE, "/api/sales/orders/" + order + "/deliver?preview=true", command);
    assertThat(preview.ok().body().has("number")).isFalse();
    assertThat(everything()).isEqualTo(before);

    var real = api.post(WAREHOUSE, "/api/sales/orders/" + order + "/deliver", command);
    assertThat(entry(real)).isEqualTo(entry(preview)).isNotEmpty();
    assertThat(everything()).isNotEqualTo(before);
  }

  private String everything() {
    return db.sql(
            """
            select (select count(*) from journal_line) || ' ' || (select count(*) from stock_move) || ' '
              || (select count(*) from audit_log) || ' ' || (select sum(last) from number_series) || ' '
              || (select string_agg(p::text, ',' order by p.id) from product p) || ' '
              || (select string_agg(l::text, ',' order by l.id) from sales_order_line l)
            """)
        .query(String.class)
        .single();
  }

  private String invoiced(long customer, long product, int qty, long price) {
    String order =
        api.post(SALES, "/api/sales/orders", order(customer, line(product, qty, price))).number();
    api.post(SALES, "/api/sales/orders/" + order + "/confirm", "").ok();
    String delivery =
        api.post(
                WAREHOUSE,
                "/api/sales/orders/" + order + "/deliver",
                Map.of("lines", List.of(pieces(product, qty))))
            .number();
    return api.post(ACCOUNTANT, "/api/sales/deliveries/" + delivery + "/invoice", "{}").number();
  }

  private Map<String, Object> order(long customer, Map<String, Object> line) {
    return Map.of("customerId", customer, "warehouseId", company.quoz, "lines", List.of(line));
  }

  private Map<String, Object> purchase(long supplier, Map<String, Object> line) {
    return Map.of("supplierId", supplier, "warehouseId", company.quoz, "lines", List.of(line));
  }

  private Map<String, Object> transfer(long product, int qty) {
    return Map.of(
        "fromId", company.quoz, "toId", company.sajaa, "lines", List.of(pieces(product, qty)));
  }

  private static Map<String, Object> bill(String reference, Map<String, Object> line) {
    return Map.of("reference", reference, "lines", List.of(line));
  }

  private static Map<String, Object> receipt(long customer, String invoice, long amount) {
    return Map.of(
        "customerId",
        customer,
        "method",
        "BANK",
        "invoices",
        List.of(Map.of("invoice", invoice, "amount", amount)));
  }

  private static Map<String, Object> payment(long supplier, String bill, long amount) {
    return Map.of(
        "supplierId",
        supplier,
        "method",
        "BANK",
        "bills",
        List.of(Map.of("bill", bill, "amount", amount)));
  }

  private static Map<String, Object> line(long product, int qty, long price) {
    return Map.of("productId", product, "qty", qty, "unitPrice", price);
  }

  private static Map<String, Object> pieces(long product, int qty) {
    return Map.of("productId", product, "qty", qty);
  }

  /** Every line of the entry as "account +debit" or "account -credit". */
  private static List<String> entry(Api.Answer done) {
    List<String> lines = new ArrayList<>();
    for (var entry : done.ok().body().path("entries")) {
      for (var l : entry.path("lines")) {
        long amount = l.path("debit").asLong() - l.path("credit").asLong();
        lines.add(l.path("account").asString() + " " + (amount > 0 ? "+" : "") + amount);
      }
    }
    return lines;
  }

  private String document(String number) {
    var document = api.get(OWNER, "/api/documents/" + number).ok().body();
    return document.path("status").asString()
        + ", "
        + document.path("open").asString("nothing")
        + " open";
  }

  private String stock(long product) {
    return db.sql(
            "select sum(on_hand) || ' on hand, ' || sum(reserved) || ' reserved' from stock_level where product_id = :p")
        .param("p", product)
        .query(String.class)
        .single();
  }
}
