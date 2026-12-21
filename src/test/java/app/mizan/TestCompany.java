package app.mizan;

import app.mizan.identity.Users;
import app.mizan.ledger.AccountRole;
import app.mizan.ledger.EntryDraft;
import app.mizan.ledger.Ledger;
import app.mizan.parties.Parties;
import app.mizan.people.Employees;
import app.mizan.shared.Actor;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.Role;
import app.mizan.stock.Products;
import app.mizan.stock.Stock;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A company with five people, two warehouses and money in the bank. Each test makes the products
 * and the customers that it needs, so that no test depends on another.
 */
class TestCompany implements SmartInitializingSingleton {
  static final String PASSWORD = "Test@12345";

  private final Users users;
  private final Parties parties;
  private final Products products;
  private final Stock stock;
  private final Employees employees;
  private final Ledger ledger;
  private final JdbcClient db;
  private final TransactionTemplate transaction;
  private final Map<Role, Actor> people = new EnumMap<>(Role.class);
  private final AtomicInteger next = new AtomicInteger(1);

  final LocalDate today;
  final LocalDate start;
  long quoz;
  long sajaa;
  long employee;

  TestCompany(
      Users users,
      Parties parties,
      Products products,
      Stock stock,
      Employees employees,
      Ledger ledger,
      JdbcClient db,
      BusinessClock clock,
      PlatformTransactionManager transactions) {
    this.users = users;
    this.parties = parties;
    this.products = products;
    this.stock = stock;
    this.employees = employees;
    this.ledger = ledger;
    this.db = db;
    this.transaction = new TransactionTemplate(transactions);
    this.today = clock.today();
    this.start = today.withDayOfMonth(1).minusMonths(4);
  }

  static String email(Role role) {
    return role.name().toLowerCase() + "@test.example";
  }

  @Override
  public void afterSingletonsInstantiated() {
    for (Role role : Role.values()) {
      people.put(role, users.create(email(role), "Test " + role, "اختبار", role, PASSWORD));
    }
    db.sql(
            """
            insert into company (name_en, name_ar, trn, trade_licence, address_en, address_ar, emirate, phone, employer_id, routing_code, iban, books_start)
            values ('Test Company', 'شركة اختبار', '100000000000003', 'TEST-1', 'Nowhere', 'لا مكان', 'DXB', '0', '0000000000001', '999000001',
                    'AE009990000000000000001', :start)
            """)
        .param("start", start)
        .update();
    quoz = warehouse("QUOZ", "DXB");
    sajaa = warehouse("SAJAA", "SHJ");
    in(
        Role.ACCOUNTANT,
        () ->
            ledger.post(
                EntryDraft.of(start, "Opening balances")
                    .debit(AccountRole.BANK, 5_000_000_00)
                    .debit(AccountRole.CASH, 100_000_00)
                    .credit(AccountRole.CAPITAL, 5_100_000_00)));
    employee =
        as(
            Role.ACCOUNTANT,
            () ->
                employees.hire(
                    new Employees.SaveEmployee(
                        "Test Person",
                        "شخص اختبار",
                        "Tester",
                        "مختبر",
                        start.minusYears(1),
                        null,
                        3_000_00,
                        1_000_00,
                        500_00,
                        "00000000000001",
                        "999000001",
                        "AE009990000000000000100")));
  }

  private long warehouse(String code, String emirate) {
    return db.sql(
            "insert into warehouse (code, name_en, name_ar, emirate) values (:code, :code, :code, :emirate) returning id")
        .param("code", code)
        .param("emirate", emirate)
        .query(Long.class)
        .single();
  }

  /** A new product with this many pieces in the first warehouse. */
  long product(int pieces, long cost, long price) {
    int n = next.getAndIncrement();
    long id =
        as(
            Role.BUYER,
            () ->
                products.create(
                    new Products.SaveProduct(
                        "TEST-" + n,
                        "Test product " + n,
                        "صنف " + n,
                        "TOOLS",
                        "PIECE",
                        price,
                        cost,
                        null,
                        0,
                        1)));
    if (pieces > 0) {
      in(
          Role.ACCOUNTANT,
          () -> {
            stock.open(quoz, today, List.of(new Stock.Quantity(id, pieces)));
            return null;
          });
    }
    return id;
  }

  long customer(long creditLimit) {
    return party(Parties.Kind.CUSTOMER, false, creditLimit);
  }

  long customerAbroad() {
    return party(Parties.Kind.CUSTOMER, true, 1_000_000_00);
  }

  long supplier() {
    return party(Parties.Kind.SUPPLIER, false, 0);
  }

  private long party(Parties.Kind kind, boolean export, long limit) {
    int n = next.getAndIncrement();
    return as(
        Role.ACCOUNTANT,
        () ->
            parties.create(
                kind,
                new Parties.SaveParty(
                    "Test party " + n,
                    "طرف " + n,
                    null,
                    export ? null : "DXB",
                    export ? "OM" : null,
                    export,
                    null,
                    null,
                    null,
                    30,
                    limit)));
  }

  Actor person(Role role) {
    return people.get(role);
  }

  <T> T as(Role role, Supplier<T> work) {
    return person(role).call(work::get);
  }

  <T> T in(Role role, Supplier<T> work) {
    return as(role, () -> transaction.execute(status -> work.get()));
  }
}
