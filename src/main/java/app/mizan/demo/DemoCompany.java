package app.mizan.demo;

import app.mizan.demo.DemoData.Party;
import app.mizan.demo.DemoData.Product;
import app.mizan.identity.Users;
import app.mizan.ledger.AccountRole;
import app.mizan.ledger.EntryDraft;
import app.mizan.ledger.Ledger;
import app.mizan.ledger.MoneyMethod;
import app.mizan.ledger.Periods;
import app.mizan.parties.Parties;
import app.mizan.people.Employees;
import app.mizan.people.Gratuity;
import app.mizan.people.Payroll;
import app.mizan.purchasing.Bills;
import app.mizan.purchasing.PurchaseOrders;
import app.mizan.sales.Invoices;
import app.mizan.sales.Orders;
import app.mizan.sales.Quotations;
import app.mizan.shared.Actor;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Dates;
import app.mizan.shared.PricedLine.LineInput;
import app.mizan.shared.Reason;
import app.mizan.shared.Role;
import app.mizan.stock.PieceCount;
import app.mizan.stock.Products;
import app.mizan.stock.Stock;
import app.mizan.stock.Warehousing;
import app.mizan.tax.VatReturns;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Plays the business day by day. Every step puts the next one into the agenda: an offer is answered
 * after some days, an order is delivered, a delivery invoiced, an invoice paid late or in time.
 * Whatever is planned for after today simply has not happened yet, and is the work that a visitor
 * finds on the first page.
 */
@Component
class DemoCompany {
  private static final int DUBAI = 0;
  private static final int SHARJAH = 1;
  private static final int ABU_DHABI = 2;

  private final Users users;
  private final Parties parties;
  private final Products products;
  private final Stock stock;
  private final Warehousing warehousing;
  private final Quotations quotations;
  private final Orders orders;
  private final Invoices invoices;
  private final PurchaseOrders purchaseOrders;
  private final Bills bills;
  private final Employees employees;
  private final Payroll payroll;
  private final Ledger ledger;
  private final Periods periods;
  private final VatReturns vatReturns;
  private final BusinessClock clock;
  private final JdbcClient db;
  private final TransactionTemplate transaction;

  private Random random;
  private Actor owner;
  private Actor sales;
  private Actor buyer;
  private Actor accountant;
  private Actor keeper;
  private List<Long> customers;
  private List<Long> suppliers;
  private List<Long> goods;
  private long[] warehouses;
  private TreeMap<LocalDate, List<Runnable>> agenda;
  private LocalDate day;
  private LocalDate today;
  private int minute;
  private int billNo;
  private int invoiceNo;

  DemoCompany(
      Users users,
      Parties parties,
      Products products,
      Stock stock,
      Warehousing warehousing,
      Quotations quotations,
      Orders orders,
      Invoices invoices,
      PurchaseOrders purchaseOrders,
      Bills bills,
      Employees employees,
      Payroll payroll,
      Ledger ledger,
      Periods periods,
      VatReturns vatReturns,
      BusinessClock clock,
      JdbcClient db,
      PlatformTransactionManager transactions) {
    this.users = users;
    this.parties = parties;
    this.products = products;
    this.stock = stock;
    this.warehousing = warehousing;
    this.quotations = quotations;
    this.orders = orders;
    this.invoices = invoices;
    this.purchaseOrders = purchaseOrders;
    this.bills = bills;
    this.employees = employees;
    this.payroll = payroll;
    this.ledger = ledger;
    this.periods = periods;
    this.vatReturns = vatReturns;
    this.clock = clock;
    this.db = db;
    this.transaction = new TransactionTemplate(transactions);
  }

  void build(IntConsumer progress) {
    random = new Random(20260601);
    agenda = new TreeMap<>();
    billNo = 4100;
    invoiceNo = 0;
    today = clock.today();
    LocalDate start = Dates.monthOf(today).minusMonths(6);
    day = start;
    minute = 0;
    people();
    masterData(start);
    opening(start);
    long days = start.until(today, java.time.temporal.ChronoUnit.DAYS);
    for (; !day.isAfter(today); day = day.plusDays(1)) {
      minute = 0;
      monthly();
      if (day.getDayOfWeek() != DayOfWeek.SUNDAY) {
        while (!agenda.isEmpty() && !agenda.firstKey().isAfter(day)) {
          agenda.pollFirstEntry().getValue().forEach(Runnable::run);
        }
        workday();
      }
      progress.accept((int) (99 * start.until(day, java.time.temporal.ChronoUnit.DAYS) / days));
    }
    day = today;
    today();
  }

  // Who and what ---------------------------------------------------------------------------------

  private void people() {
    String password = DemoData.PASSWORD;
    owner =
        users.create("owner@mizan.demo", "Salem Al Waraqi", "سالم الورقي", Role.OWNER, password);
    sales = users.create("sales@mizan.demo", "Dina Qalam", "دينا قلم", Role.SALES, password);
    buyer = users.create("buyer@mizan.demo", "Karim Tawfir", "كريم توفير", Role.BUYER, password);
    accountant =
        users.create(
            "accountant@mizan.demo", "Huda Mizani", "هدى ميزاني", Role.ACCOUNTANT, password);
    keeper = users.create("warehouse@mizan.demo", "Omar Raff", "عمر رف", Role.WAREHOUSE, password);
  }

  private void masterData(LocalDate start) {
    db.sql(
            """
            insert into company (name_en, name_ar, trn, trade_licence, address_en, address_ar, emirate, phone, employer_id, routing_code, iban, books_start)
            values ('Paper Palace Building Supplies', 'قصر الورق لمواد البناء', '100000000000003', 'DEMO-000001',
                    'Shed 0, Nowhere Street, Al Quoz, Dubai', 'مستودع 0، شارع اللامكان، القوز، دبي', 'DXB',
                    '+971 4 555 0100', '0000000000001', '999000001', 'AE009990000000000000001', :start)
            """)
        .param("start", start)
        .update();
    db.sql(
            """
            insert into warehouse (code, name_en, name_ar, emirate) values
              ('QUOZ', 'Al Quoz', 'القوز', 'DXB'), ('SAJAA', 'Al Sajaa', 'الصجعة', 'SHJ'), ('MUSAFFAH', 'Musaffah', 'مصفح', 'AUH')
            """)
        .update();
    warehouses =
        db.sql("select id from warehouse order by id").query(Long.class).list().stream()
            .mapToLong(Long::longValue)
            .toArray();
    suppliers = parties(Parties.Kind.SUPPLIER, DemoData.SUPPLIERS, 200);
    customers = parties(Parties.Kind.CUSTOMER, DemoData.CUSTOMERS, 100);
    goods = new ArrayList<>();
    for (Product p : DemoData.PRODUCTS) {
      goods.add(
          as(
              buyer,
              () ->
                  products.create(
                      new Products.SaveProduct(
                          p.sku(),
                          p.en(),
                          p.ar(),
                          p.category(),
                          p.unit(),
                          fils(p.sell()),
                          fils(p.buy()),
                          suppliers.get(p.supplier()),
                          p.reorder(),
                          p.pack()))));
    }
  }

  private List<Long> parties(Parties.Kind kind, List<Party> list, int numbers) {
    List<Long> ids = new ArrayList<>();
    for (Party p : list) {
      int n = numbers + ids.size();
      String mail = p.en().toLowerCase().replaceAll("[^a-z]+", "-").replaceAll("-$", "");
      ids.add(
          as(
              accountant,
              () ->
                  parties.create(
                      kind,
                      new Parties.SaveParty(
                          p.en(),
                          p.ar(),
                          // The corner shop is too small to be registered for VAT.
                          p.emirate() == null || p.terms() == 0
                              ? null
                              : "100%07d00003".formatted(n),
                          p.emirate(),
                          p.emirate() == null ? "OM" : null,
                          p.emirate() == null,
                          p.emirate() == null
                              ? "+968 24 555 01%02d".formatted(n % 100)
                              : "+971 4 555 01%02d".formatted(n % 100),
                          "accounts@" + mail + ".example",
                          "Unit %d, Example Street".formatted(n),
                          p.terms(),
                          p.limit() * 100))));
    }
    return ids;
  }

  private void opening(LocalDate start) {
    long provision = 0;
    for (int i = 0; i < DemoData.PEOPLE.size(); i++) {
      var p = DemoData.PEOPLE.get(i);
      // A negative number of months means that this person starts while the company is running.
      LocalDate joined =
          start.minusMonths(p.monthsBefore()).withDayOfMonth(p.monthsBefore() < 0 ? 12 : 1 + i * 2);
      long earned =
          p.monthsBefore() < 0 ? 0 : Gratuity.earned(p.basic() * 100L, joined, start.minusDays(1));
      provision += earned;
      var command =
          new Employees.SaveEmployee(
              p.en(),
              p.ar(),
              p.jobEn(),
              p.jobAr(),
              joined,
              null,
              p.basic() * 100L,
              p.housing() * 100L,
              p.transport() * 100L,
              "%014d".formatted(i + 1),
              "999000001",
              "AE00999%016d".formatted(100 + i));
      as(accountant, () -> employees.hire(command, earned));
    }
    long owed = provision;
    in(
        accountant,
        () -> {
          ledger.post(
              EntryDraft.of(start, "Opening balances")
                  .debit(AccountRole.BANK, 300_000_00)
                  .debit(AccountRole.CASH, 6_000_00)
                  .debit(AccountRole.EQUIPMENT, 252_000_00)
                  .credit(AccountRole.DEPRECIATION, 84_000_00)
                  .credit(AccountRole.GRATUITY, owed)
                  .credit(AccountRole.CAPITAL, 474_000_00 - owed));
          for (int w = 0; w < warehouses.length; w++) {
            double part = w == DUBAI ? 1.25 : w == SHARJAH ? 0.45 : 0.35;
            List<Stock.Quantity> pieces = new ArrayList<>();
            for (int i = 0; i < goods.size(); i++) {
              int qty =
                  (int)
                      (DemoData.PRODUCTS.get(i).reorder()
                          * part
                          * (0.9 + random.nextDouble() * 0.4));
              if (qty > 0) pieces.add(new Stock.Quantity(goods.get(i), qty));
            }
            stock.open(warehouses[w], start, pieces);
          }
        });
  }

  // A day
  // ------------------------------------------------------------------------------------------

  private void workday() {
    int offers = 1 + random.nextInt(2) + (random.nextInt(3) == 0 ? 1 : 0);
    for (int i = 0; i < offers; i++) offer();
    if (random.nextInt(100) < 45) directOrder();
    if (day.getDayOfWeek() == DayOfWeek.MONDAY || day.getDayOfWeek() == DayOfWeek.WEDNESDAY)
      reorder();
    if (day.getDayOfWeek() == DayOfWeek.TUESDAY || day.getDayOfWeek() == DayOfWeek.FRIDAY) refill();
    if (day.getDayOfWeek() == DayOfWeek.THURSDAY) paySuppliers();
    if (day.getDayOfMonth() == 26 || day.getDayOfMonth() == 13) count();
  }

  private void monthly() {
    LocalDate month = Dates.monthOf(day);
    boolean lastDay = day.plusDays(1).getDayOfMonth() == 1;
    int d = day.getDayOfMonth();
    if (d == 1) journal("Rent of the warehouses and the office", "6200", "1110", 16_500_00);
    if (d == 5 || d == 19) journal("Fuel cards", "6400", "1110", 3_100_00 + random.nextInt(90_000));
    if (d == 12)
      journal("Electricity, water, phone", "6300", "1110", 4_250_00 + random.nextInt(80_000));
    if (d == 22)
      journal("Tea, paper and printer ink", "6900", "1100", 280_00 + random.nextInt(12_000));
    if (d == 27) journal("Bank charges", "6900", "1110", 145_00 + random.nextInt(4_000));
    if (lastDay) {
      journal("Depreciation of vehicles and equipment", "6500", "1690", 3_500_00);
      var trainee =
          db.sql("select id from employee where code = 'E-007'").query(Long.class).single();
      int overtime = random.nextInt(4) * 150_00;
      String run =
          as(
              accountant,
              () ->
                  payroll.run(
                      new Payroll.RunPayroll(
                          month,
                          List.of(
                              new Payroll.Change(
                                  trainee, overtime, month.getMonthValue() % 4 == 0 ? 2 : 0)))));
      plan(2, () -> as(accountant, () -> payroll.pay(run, new Payroll.PaySalaries(null))));
    }
    if (d == 9) {
      // The month before is left for the visitor to close.
      LocalDate before = month.minusMonths(1);
      boolean known =
          db.sql("select exists (select 1 from fiscal_period where month = :m)")
              .param("m", before)
              .query(Boolean.class)
              .single();
      if (known && before.isBefore(Dates.monthOf(today).minusMonths(1))) {
        in(accountant, () -> periods.close(before));
      }
    }
    if (d == 20 && month.getMonthValue() % 3 == 1) {
      var quarter = month.minusMonths(3);
      if (!quarter.plusMonths(3).isBefore(Dates.monthOf(today).minusMonths(6))
          && vatReturns.of(quarter).canFile()
          && vatReturns.of(quarter).outputVat() > 0) {
        as(accountant, () -> vatReturns.file(quarter));
      }
    }
  }

  private void offer() {
    int c = customer();
    var lines = basket(c);
    String number =
        as(
            sales,
            () ->
                quotations.create(
                    new Quotations.CreateQuotation(
                        customers.get(c),
                        warehouses[warehouseOf(c)],
                        day.plusDays(14),
                        null,
                        lines)));
    int luck = random.nextInt(100);
    if (luck < 58) {
      plan(
          1 + random.nextInt(5),
          () -> {
            String order = as(sales, () -> quotations.accept(number));
            confirm(order, c);
          });
    } else if (luck < 82) {
      plan(2 + random.nextInt(8), () -> as(sales, () -> quotations.decline(number)));
    }
  }

  private void directOrder() {
    int c = customer();
    var lines = basket(c);
    String number =
        as(
            sales,
            () ->
                orders.create(
                    new Orders.CreateOrder(
                        customers.get(c), warehouses[warehouseOf(c)], null, null, lines)));
    confirm(number, c);
  }

  private void confirm(String number, int c) {
    try {
      as(sales, () -> orders.confirm(number));
    } catch (BusinessRule e) {
      if (!e.code().equals("short_of_stock")) throw e;
      plan(2, () -> confirmOrGiveUp(number, c, 6));
      return;
    }
    if (statusOf(number).equals("WAITING")) {
      long total =
          db.sql("select total from sales_order where number = :n")
              .param("n", number)
              .query(Long.class)
              .single();
      Actor boss = total <= Role.ACCOUNTANT.approvalLimit() ? accountant : owner;
      plan(
          1,
          () -> {
            if (random.nextInt(100) < 14) {
              as(
                  boss,
                  () ->
                      orders.reject(number, new Reason("Two invoices are more than a month late")));
              return;
            }
            approve(number, c, boss);
          });
    } else {
      plan(1 + random.nextInt(3), () -> deliver(number, c));
    }
  }

  private void confirmOrGiveUp(String number, int c, int tries) {
    try {
      as(sales, () -> orders.confirm(number));
    } catch (BusinessRule e) {
      if (!e.code().equals("short_of_stock")) throw e;
      if (tries > 0) plan(2, () -> confirmOrGiveUp(number, c, tries - 1));
      else
        as(
            sales,
            () ->
                orders.cancel(
                    number, new Reason("The customer did not want to wait for the goods")));
      return;
    }
    if (statusOf(number).equals("WAITING")) plan(1, () -> approve(number, c, owner));
    else plan(1, () -> deliver(number, c));
  }

  private void approve(String number, int c, Actor boss) {
    try {
      as(boss, () -> orders.approve(number));
      plan(1 + random.nextInt(2), () -> deliver(number, c));
    } catch (BusinessRule e) {
      if (!e.code().equals("short_of_stock")) throw e;
      plan(3, () -> approve(number, c, boss));
    }
  }

  private void deliver(String number, int c) {
    record Open(long productId, int open) {}
    var open =
        db.sql(
                """
                select l.product_id, l.qty - l.delivered as open from sales_order_line l join sales_order o on o.id = l.order_id
                where o.number = :n and l.delivered < l.qty order by l.line_no
                """)
            .param("n", number)
            .query(Open.class)
            .list();
    boolean part = open.size() > 1 && random.nextInt(100) < 14;
    var now = part ? open.subList(0, (open.size() + 1) / 2) : open;
    String delivery =
        as(
            keeper,
            () ->
                orders.deliver(
                    number,
                    new Orders.Deliver(
                        null,
                        null,
                        now.stream().map(l -> new PieceCount(l.productId(), l.open())).toList())));
    if (part) plan(3 + random.nextInt(3), () -> deliver(number, c));
    plan(random.nextInt(2), () -> invoice(delivery, c));
  }

  private void invoice(String delivery, int c) {
    String invoice =
        as(accountant, () -> invoices.invoice(delivery, new Invoices.InvoiceDelivery(null)));
    invoiceNo++;
    var customer = DemoData.CUSTOMERS.get(c);
    if (invoiceNo % 21 == 0) plan(3 + random.nextInt(6), () -> goodsBack(invoice));
    int wait = customer.terms() + Math.max(-4, customer.late() + random.nextInt(9) - 4);
    plan(Math.max(0, wait), () -> collect(c));
  }

  /**
   * The customer pays what is due by then, sometimes several invoices at once, sometimes a part.
   */
  private void collect(int c) {
    record Open(String number, long open) {}
    int late = DemoData.CUSTOMERS.get(c).late();
    var due =
        db.sql(
                """
                select number, open from invoice where customer_id = :c and open > 0 and due_date <= cast(:day as date) - :late + 5 order by due_date
                """)
            .param("c", customers.get(c))
            .param("day", day)
            .param("late", late)
            .query(Open.class)
            .list();
    if (due.isEmpty()) return;
    boolean part = random.nextInt(100) < 9;
    List<Invoices.InvoiceShare> shares = new ArrayList<>();
    for (Open o : due) {
      long amount = part && o == due.getLast() ? Math.max(1, o.open() / 200_00 * 100_00) : o.open();
      shares.add(new Invoices.InvoiceShare(o.number(), Math.min(o.open(), Math.max(1, amount))));
    }
    boolean cash = DemoData.CUSTOMERS.get(c).terms() == 0;
    as(
        accountant,
        () ->
            invoices.receive(
                new Invoices.RecordReceipt(
                    customers.get(c),
                    null,
                    cash ? MoneyMethod.CASH : MoneyMethod.BANK,
                    cash ? null : "TT-%06d".formatted(random.nextInt(1_000_000)),
                    shares)));
    if (part) plan(12, () -> collect(c));
    long box = balance("CASH");
    if (box > 15_000_00)
      journal("Cash taken to the bank", "1110", "1100", box / 100_00 * 100_00 - 4_000_00);
  }

  private void goodsBack(String invoice) {
    record Line(long productId, int qty) {}
    var line =
        db.sql(
                "select l.product_id, l.qty from invoice_line l join invoice i on i.id = l.invoice_id where i.number = :n order by l.net desc limit 1")
            .param("n", invoice)
            .query(Line.class)
            .single();
    boolean broken = random.nextInt(3) == 0;
    as(
        accountant,
        () ->
            invoices.credit(
                invoice,
                new Invoices.CreditInvoice(
                    null,
                    broken ? "Broken on the way" : "Ordered too many",
                    !broken,
                    List.of(new PieceCount(line.productId(), Math.max(1, line.qty() / 8))))));
  }

  // Buying
  // -------------------------------------------------------------------------------------------

  private void reorder() {
    Map<Integer, List<LineInput>> bySupplier = new LinkedHashMap<>();
    for (int i = 0; i < goods.size(); i++) {
      Product p = DemoData.PRODUCTS.get(i);
      int short_ = p.reorder() - available(goods.get(i));
      if (short_ <= 0) continue;
      int qty = (short_ / p.pack() + 1) * p.pack();
      // Prices move a little over the months, as the moving average has to show.
      double drift = 1 + 0.012 * (day.getMonthValue() % 5 - 2) + random.nextInt(9) * 0.002;
      bySupplier
          .computeIfAbsent(p.supplier(), k -> new ArrayList<>())
          .add(new LineInput(goods.get(i), qty, fils(p.buy() * drift)));
    }
    bySupplier.forEach((s, lines) -> {
      String number =
          as(
              buyer,
              () ->
                  purchaseOrders.create(
                      new PurchaseOrders.CreatePurchaseOrder(
                          suppliers.get(s),
                          warehouses[DUBAI],
                          day.plusDays(4 + s % 3),
                          null,
                          lines)));
      plan(random.nextInt(2), () -> approvePurchase(number, s));
    });
  }

  private int available(long product) {
    return db.sql(
            """
            select ((select coalesce(sum(on_hand - reserved), 0) from stock_level where product_id = :p)
                  + (select coalesce(sum(l.qty - l.received), 0) from purchase_order_line l join purchase_order o on o.id = l.order_id
                     where l.product_id = :p and o.status in ('WAITING', 'APPROVED', 'PARTLY_RECEIVED'))
                  - (select coalesce(sum(l.qty), 0) from sales_order_line l join sales_order o on o.id = l.order_id
                     where l.product_id = :p and o.status in ('DRAFT', 'WAITING')))::int
            """)
        .param("p", product)
        .query(Integer.class)
        .single();
  }

  private void approvePurchase(String number, int s) {
    long total =
        db.sql("select total from purchase_order where number = :n")
            .param("n", number)
            .query(Long.class)
            .single();
    Actor boss = total <= Role.ACCOUNTANT.approvalLimit() ? accountant : owner;
    as(boss, () -> purchaseOrders.approve(number));
    plan(3 + random.nextInt(4), () -> goodsArrive(number, s, 0));
  }

  private void goodsArrive(String number, int s, int round) {
    record Open(long productId, int open) {}
    var open =
        db.sql(
                """
                select l.product_id, l.qty - l.received as open from purchase_order_line l join purchase_order o on o.id = l.order_id
                where o.number = :n and l.received < l.qty order by l.line_no
                """)
            .param("n", number)
            .query(Open.class)
            .list();
    boolean part = round == 0 && random.nextInt(100) < 18;
    var lines =
        open.stream()
            .map(
                l -> new PieceCount(l.productId(), part ? Math.max(1, l.open() * 3 / 5) : l.open()))
            .toList();
    as(
        keeper,
        () ->
            purchaseOrders.receive(
                number,
                new PurchaseOrders.ReceiveGoods(
                    null, "DO-%05d".formatted(random.nextInt(100_000)), null, lines)));
    plan(1 + random.nextInt(3), () -> billArrives(number, s, lines));
    if (part) plan(4 + random.nextInt(4), () -> goodsArrive(number, s, 1));
  }

  private void billArrives(String number, int s, List<PieceCount> pieces) {
    billNo++;
    // Every now and then a supplier bills more than was agreed.
    boolean dearer = billNo % 13 == 0;
    var lines = billLines(number, pieces, dearer ? 1.045 : 1);
    String reference = DemoData.SUPPLIERS.get(s).en().substring(0, 2).toUpperCase() + "-" + billNo;
    String bill =
        as(accountant, () -> bills.enter(number, new Bills.EnterBill(null, reference, lines)));
    if (statusOf(bill, "bill").equals("HELD") && random.nextInt(3) > 0) {
      plan(
          3,
          () ->
              as(
                  accountant,
                  () ->
                      bills.acceptDifference(
                          bill, new Reason("The supplier announced the new price by email"))));
    }
  }

  private List<LineInput> billLines(String order, List<PieceCount> pieces, double factor) {
    Map<Long, Long> prices = new LinkedHashMap<>();
    db.sql(
            "select l.product_id, l.unit_price from purchase_order_line l join purchase_order o on o.id = l.order_id where o.number = :n")
        .param("n", order)
        .query((rs, i) -> prices.put(rs.getLong(1), rs.getLong(2)))
        .list();
    return pieces.stream()
        .map(p ->
            new LineInput(p.productId(), p.qty(), Math.round(prices.get(p.productId()) * factor)))
        .toList();
  }

  private void paySuppliers() {
    record Due(long supplierId, String number, long open) {}
    Map<Long, List<Bills.BillShare>> bySupplier = new LinkedHashMap<>();
    db
        .sql(
            "select supplier_id, number, open from bill where open > 0 and due_date <= cast(:day as date) + 6 order by supplier_id, due_date")
        .param("day", day)
        .query(Due.class)
        .list()
        .stream()
        .forEach(d ->
            bySupplier
                .computeIfAbsent(d.supplierId(), k -> new ArrayList<>())
                .add(new Bills.BillShare(d.number(), d.open())));
    bySupplier.forEach((supplier, shares) ->
        as(
            accountant,
            () ->
                bills.pay(
                    new Bills.PaySupplier(
                        supplier,
                        null,
                        MoneyMethod.BANK,
                        "TT-%06d".formatted(random.nextInt(1_000_000)),
                        shares))));
  }

  // The warehouse
  // ----------------------------------------------------------------------------------

  /** Everything arrives in Al Quoz. The two smaller warehouses are filled up from there. */
  private void refill() {
    for (int w : new int[] {SHARJAH, ABU_DHABI}) {
      List<PieceCount> lines = new ArrayList<>();
      for (int i = 0; i < goods.size(); i++) {
        int target = (int) (DemoData.PRODUCTS.get(i).reorder() * (w == SHARJAH ? 0.45 : 0.35));
        int there = free(goods.get(i), warehouses[w]);
        int here = free(goods.get(i), warehouses[DUBAI]);
        int qty = Math.min(target - there, here / 2);
        if (there < target * 0.6 && qty > 0) lines.add(new PieceCount(goods.get(i), qty));
      }
      if (!lines.isEmpty()) {
        as(
            keeper,
            () ->
                warehousing.transfer(
                    new Warehousing.Transfer(warehouses[DUBAI], warehouses[w], null, null, lines)));
      }
    }
  }

  private int free(long product, long warehouse) {
    return db.sql(
            "select coalesce((select on_hand - reserved from stock_level where product_id = :p and warehouse_id = :w), 0)")
        .param("p", product)
        .param("w", warehouse)
        .query(Integer.class)
        .single();
  }

  private void count() {
    record Level(long productId, int onHand, int reserved) {}
    long warehouse = warehouses[random.nextInt(3)];
    var levels =
        db.sql(
                "select product_id, on_hand, reserved from stock_level where warehouse_id = :w and on_hand > 10 order by md5(product_id::text || :salt) limit 7")
            .param("w", warehouse)
            .param("salt", day.toString())
            .query(Level.class)
            .list();
    if (levels.isEmpty()) return;
    var lines =
        levels.stream()
            .map(l -> {
              int diff =
                  random.nextInt(10) < 7 ? 0 : random.nextInt(4) == 0 ? 1 : -1 - random.nextInt(3);
              return new Warehousing.Counted(
                  l.productId(), Math.max(l.reserved(), l.onHand() + diff));
            })
            .toList();
    as(
        keeper,
        () -> warehousing.count(new Warehousing.Count(warehouse, null, "Monthly count", lines)));
  }

  // Today
  // --------------------------------------------------------------------------------------------

  /**
   * Makes sure that every kind of open question can be found, whatever day the demo is built on.
   */
  private void today() {
    // A bill for a higher price, and one for goods that never came.
    var toBill =
        db.sql(
                """
                select o.number from purchase_order o where exists (
                  select 1 from purchase_order_line l where l.order_id = o.id and l.received > l.billed)
                  and not exists (select 1 from bill b where b.order_id = o.id) order by o.id desc limit 1
                """)
            .query(String.class)
            .optional();
    String priced = toBill.orElseGet(() -> arrived(9, 1.0));
    as(
        accountant,
        () ->
            bills.enter(
                priced, new Bills.EnterBill(null, "QU-" + ++billNo, received(priced, 1.06, 0))));
    String shorted = arrived(23, 0.6);
    as(
        accountant,
        () ->
            bills.enter(
                shorted, new Bills.EnterBill(null, "SE-" + ++billNo, received(shorted, 1, 1))));

    // Two purchase orders for a second person: one within the limit of the accountant, one above.
    order(26, 40);
    order(6, 900);

    // An order above the credit limit, one that is short of stock, one to deliver, one to invoice.
    int slow = 11;
    String big =
        as(
            sales,
            () ->
                orders.create(
                    new Orders.CreateOrder(
                        customers.get(slow),
                        warehouses[DUBAI],
                        today.plusDays(4),
                        "For the new pontoon",
                        List.of(plenty(0), plenty(1), plenty(2)))));
    long limit = parties.require(Parties.Kind.CUSTOMER, customers.get(slow)).creditLimit();
    // The limit was cut after late payments, so that this order needs a second person.
    in(accountant, () -> creditLimit(slow, 1_000_00));
    as(sales, () -> orders.confirm(big));
    in(accountant, () -> creditLimit(slow, limit));
    as(
        sales,
        () ->
            orders.create(
                new Orders.CreateOrder(
                    customers.get(2),
                    warehouses[SHARJAH],
                    today.plusDays(6),
                    null,
                    List.of(
                        new LineInput(goods.get(15), 90, fils(425.00)),
                        new LineInput(goods.get(12), 40, fils(43.25))))));
    for (int c : new int[] {4, 6}) {
      var lines = List.of(plenty(c), plenty(c + 1));
      var command =
          new Orders.CreateOrder(
              customers.get(c), warehouses[DUBAI], today.plusDays(1), null, lines);
      String number = as(sales, () -> orders.create(command));
      as(sales, () -> orders.confirm(number));
      if (c == 6 && statusOf(number).equals("CONFIRMED")) {
        var part =
            List.of(
                new PieceCount(lines.get(0).productId(), lines.get(0).qty()),
                new PieceCount(lines.get(1).productId(), (lines.get(1).qty() + 1) / 2));
        as(keeper, () -> orders.deliver(number, new Orders.Deliver(null, null, part)));
      }
    }
  }

  /** Some of a product that lies in Al Quoz in good numbers. */
  private LineInput plenty(int rank) {
    record Free(long productId, int free, long salePrice) {}
    var product =
        db.sql(
                """
                select s.product_id, s.on_hand - s.reserved as free, p.sale_price
                from stock_level s join product p on p.id = s.product_id
                where s.warehouse_id = :w
                order by (s.on_hand - s.reserved)::numeric / greatest(p.reorder_point, 1) desc, p.id
                limit 1 offset :rank
                """)
            .param("w", warehouses[DUBAI])
            .param("rank", rank)
            .query(Free.class)
            .single();
    return new LineInput(product.productId(), Math.max(1, product.free() / 8), product.salePrice());
  }

  private void creditLimit(int customer, long limit) {
    db.sql("update party set credit_limit = :l where id = :id")
        .param("l", limit)
        .param("id", customers.get(customer))
        .update();
  }

  private String order(int product, int qty) {
    Product p = DemoData.PRODUCTS.get(product);
    return as(
        buyer,
        () ->
            purchaseOrders.create(
                new PurchaseOrders.CreatePurchaseOrder(
                    suppliers.get(p.supplier()),
                    warehouses[DUBAI],
                    today.plusDays(6),
                    null,
                    List.of(new LineInput(goods.get(product), qty, fils(p.buy()))))));
  }

  private String arrived(int product, double part) {
    int qty = DemoData.PRODUCTS.get(product).pack();
    String number = order(product, qty);
    as(owner, () -> purchaseOrders.approve(number));
    as(
        keeper,
        () ->
            purchaseOrders.receive(
                number,
                new PurchaseOrders.ReceiveGoods(
                    null,
                    "DO-%05d".formatted(random.nextInt(100_000)),
                    null,
                    List.of(new PieceCount(goods.get(product), (int) (qty * part))))));
    return number;
  }

  /** What a supplier would bill: everything that came, or everything that was ordered. */
  private List<LineInput> received(String order, double factor, int ordered) {
    record Line(long productId, int qty, long unitPrice) {}
    return db
        .sql(
            """
            select l.product_id, case when :all = 1 then l.qty else l.received end as qty, l.unit_price
            from purchase_order_line l join purchase_order o on o.id = l.order_id where o.number = :n and l.received > 0 order by l.line_no
            """)
        .param("all", ordered)
        .param("n", order)
        .query(Line.class)
        .list()
        .stream()
        .map(l -> new LineInput(l.productId(), l.qty(), Math.round(l.unitPrice() * factor)))
        .toList();
  }

  // Helpers
  // ------------------------------------------------------------------------------------------

  private int customer() {
    int total = DemoData.CUSTOMERS.stream().mapToInt(Party::weight).sum();
    int pick = random.nextInt(total);
    for (int i = 0; i < DemoData.CUSTOMERS.size(); i++) {
      pick -= DemoData.CUSTOMERS.get(i).weight();
      if (pick < 0) return i;
    }
    throw new IllegalStateException();
  }

  private static int warehouseOf(int customer) {
    String emirate = DemoData.CUSTOMERS.get(customer).emirate();
    return "SHJ".equals(emirate) ? SHARJAH : "AUH".equals(emirate) ? ABU_DHABI : DUBAI;
  }

  private List<LineInput> basket(int customer) {
    int size = 2 + random.nextInt(4);
    double scale = warehouseOf(customer) == DUBAI ? 1.25 : 0.7;
    Map<Integer, LineInput> lines = new LinkedHashMap<>();
    while (lines.size() < size) {
      int i = random.nextInt(goods.size());
      Product p = DemoData.PRODUCTS.get(i);
      int qty = Math.max(1, (int) (p.typical() * scale * (0.6 + random.nextDouble() * 1.4)));
      double discount = random.nextInt(4) == 0 ? 0.97 : 1;
      lines.put(i, new LineInput(goods.get(i), qty, fils(p.sell() * discount)));
    }
    return List.copyOf(lines.values());
  }

  private String statusOf(String number) {
    return statusOf(number, "sales_order");
  }

  private String statusOf(String number, String table) {
    return db.sql("select status from " + table + " where number = :n")
        .param("n", number)
        .query(String.class)
        .single();
  }

  private long balance(String role) {
    return db.sql(
            "select coalesce(sum(debit - credit), 0)::bigint from journal_line l join account a on a.code = l.account_code where a.role = :r")
        .param("r", role)
        .query(Long.class)
        .single();
  }

  private void journal(String memo, String debit, String credit, long amount) {
    var lines =
        List.of(
            new Ledger.JournalLine(debit, amount, 0), new Ledger.JournalLine(credit, 0, amount));
    as(accountant, () -> ledger.write(new Ledger.WriteJournal(null, memo, lines)));
  }

  private void plan(int days, Runnable step) {
    LocalDate when = day.plusDays(days);
    if (days == 0) step.run();
    else agenda.computeIfAbsent(when, k -> new ArrayList<>()).add(step);
  }

  private <T> T as(Actor actor, Supplier<T> work) {
    // From half past eight, some minutes for each step, and never later than now.
    minute = Math.min(14 * 60, minute + 2 + random.nextInt(7));
    Instant moment = day.atTime(8, 30).plusMinutes(minute).atZone(BusinessClock.UAE).toInstant();
    Instant latest = Instant.now();
    return clock.at(moment.isAfter(latest) ? latest : moment, () -> actor.call(work::get));
  }

  private void in(Actor actor, Runnable work) {
    as(
        actor,
        () -> {
          transaction.executeWithoutResult(s -> work.run());
          return null;
        });
  }

  private static long fils(double dirhams) {
    return Math.round(dirhams * 100);
  }
}
