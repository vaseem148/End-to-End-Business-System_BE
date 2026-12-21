package app.mizan;

import static app.mizan.shared.Role.ACCOUNTANT;
import static app.mizan.shared.Role.BUYER;
import static app.mizan.shared.Role.OWNER;
import static app.mizan.shared.Role.SALES;
import static app.mizan.shared.Role.WAREHOUSE;
import static org.assertj.core.api.Assertions.assertThat;

import app.mizan.shared.Role;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@ApiTest
class AccessTest {
  private static final Set<Role> EVERYBODY = Set.of(Role.values());
  private static final Set<Role> BOOKS = Set.of(OWNER, ACCOUNTANT);

  @Autowired Api api;

  /**
   * Passes the validation of every command, so that a refusal can only come from the role. It names
   * customers, goods and documents that do not exist, so that hardly anything comes of it.
   */
  private static final String BODY =
      """
      {
        "customerId": -1, "supplierId": -1, "warehouseId": -1, "fromId": -1, "toId": -2,
        "reason": "Test", "memo": "Test", "reference": "Test", "method": "BANK", "restock": false,
        "lines": [
          {"productId": -1, "qty": 1, "unitPrice": 1, "counted": 1, "account": "0", "debit": 1, "credit": 0},
          {"productId": -2, "qty": 1, "unitPrice": 1, "counted": 1, "account": "0", "debit": 0, "credit": 1}
        ],
        "invoices": [{"invoice": "INV-1", "amount": 1}], "bills": [{"bill": "BILL-1", "amount": 1}],
        "month": "2999-01-01", "changes": [], "joinedOn": "2999-01-01",
        "nameEn": "Role test", "nameAr": "اختبار", "positionEn": "Test", "positionAr": "اختبار",
        "basic": 1, "housing": 0, "transport": 0, "personId": "00000000000009",
        "routingCode": "999000001", "iban": "AE009990000000000000009",
        "export": false, "termsDays": 0, "creditLimit": 0,
        "sku": "ROLE-1", "category": "TOOLS", "unit": "PIECE", "salePrice": 1, "purchasePrice": 1,
        "reorderPoint": 0, "reorderQty": 1, "code": "6999"
      }
      """;

  /** Who may read and who may write, for every kind of address. */
  private static final Map<String, Set<Role>> RIGHTS =
      Map.ofEntries(
          Map.entry("GET /api/dashboard", EVERYBODY),
          Map.entry("GET /api/company", EVERYBODY),
          Map.entry("GET /api/stock/products", EVERYBODY),
          Map.entry("GET /api/stock/low", EVERYBODY),
          Map.entry("GET /api/customers", Set.of(OWNER, SALES, ACCOUNTANT, WAREHOUSE)),
          Map.entry("GET /api/suppliers", Set.of(OWNER, BUYER, ACCOUNTANT, WAREHOUSE)),
          Map.entry("GET /api/people/employees", BOOKS),
          Map.entry("GET /api/people/payroll/PR-2026-0001/salary-file", BOOKS),
          Map.entry("GET /api/reports/trial-balance", BOOKS),
          Map.entry("GET /api/reports/profit-and-loss", BOOKS),
          Map.entry("GET /api/reports/balance-sheet", BOOKS),
          Map.entry("GET /api/reports/receivables", BOOKS),
          Map.entry("GET /api/reports/payables", BOOKS),
          Map.entry("GET /api/reports/accounts/1200", BOOKS),
          Map.entry("GET /api/reports/checks", BOOKS),
          Map.entry("GET /api/ledger/periods", BOOKS),
          Map.entry("GET /api/tax/vat-returns", BOOKS),
          Map.entry(
              "GET /api/tax/electronic-invoices/INV-1",
              Set.of(OWNER, SALES, ACCOUNTANT, WAREHOUSE)),
          Map.entry("GET /api/audit", BOOKS),
          Map.entry("POST /api/customers", Set.of(OWNER, SALES, ACCOUNTANT)),
          Map.entry("POST /api/suppliers", Set.of(OWNER, BUYER, ACCOUNTANT)),
          Map.entry("POST /api/stock/products", Set.of(OWNER, BUYER)),
          Map.entry("POST /api/stock/transfers", Set.of(OWNER, WAREHOUSE)),
          Map.entry("POST /api/stock/counts", Set.of(OWNER, WAREHOUSE)),
          Map.entry("POST /api/sales/quotations", Set.of(OWNER, SALES)),
          Map.entry("POST /api/sales/orders", Set.of(OWNER, SALES)),
          Map.entry("POST /api/sales/orders/SO-1/confirm", Set.of(OWNER, SALES)),
          Map.entry("POST /api/sales/orders/SO-1/approve", BOOKS),
          Map.entry("POST /api/sales/orders/SO-1/deliver", Set.of(OWNER, WAREHOUSE)),
          Map.entry("POST /api/sales/deliveries/DN-1/invoice", BOOKS),
          Map.entry("POST /api/sales/receipts", BOOKS),
          Map.entry("POST /api/sales/invoices/INV-1/credit", BOOKS),
          Map.entry("POST /api/purchasing/orders", Set.of(OWNER, BUYER)),
          Map.entry("POST /api/purchasing/orders/PO-1/receive", Set.of(OWNER, WAREHOUSE)),
          Map.entry("POST /api/purchasing/orders/PO-1/bill", BOOKS),
          Map.entry("POST /api/purchasing/bills/BILL-1/accept", BOOKS),
          Map.entry("POST /api/purchasing/payments", BOOKS),
          Map.entry("POST /api/people/employees", BOOKS),
          Map.entry("POST /api/people/payroll", BOOKS),
          Map.entry("POST /api/people/payroll/PR-1/pay", BOOKS),
          Map.entry("POST /api/ledger/accounts", BOOKS),
          Map.entry("POST /api/ledger/journals", BOOKS),
          Map.entry("POST /api/ledger/journals/JE-1/reverse", BOOKS),
          Map.entry("POST /api/ledger/periods/2000-01-01/close", BOOKS),
          Map.entry("POST /api/tax/vat-returns/2000-01-01/file", BOOKS));

  @Test
  void eachRoleReachesItsOwnWorkAndNothingElse() {
    List<String> wrong = new ArrayList<>();
    RIGHTS.forEach((address, allowed) -> {
      for (Role role : Role.values()) {
        var answer = call(role, address);
        boolean refused = answer.status() == 403;
        boolean invalid =
            answer.code().equals("invalid") || answer.status() == 400 || answer.status() >= 500;
        if (allowed.contains(role) == refused || invalid) {
          wrong.add(role + " " + address + " -> " + answer.status() + " " + answer.body());
        }
      }
    });
    assertThat(wrong).isEmpty();
  }

  @Test
  void nobodyGetsInWithoutSigningIn() {
    for (String address : RIGHTS.keySet()) call(null, address).refused(401, "signed_out");
    call(null, "GET /api/anything").refused(401, "signed_out");
  }

  @Test
  void aDocumentThatIsNotForThisRoleIsNotShownEither() {
    String entry =
        api.post(
                ACCOUNTANT,
                "/api/ledger/journals",
                Map.of(
                    "memo",
                    "Rent of the office",
                    "lines",
                    List.of(
                        Map.of("account", "6200", "debit", 100_00, "credit", 0),
                        Map.of("account", "1110", "debit", 0, "credit", 100_00))))
            .number();
    api.get(ACCOUNTANT, "/api/documents/" + entry).ok();
    assertThat(api.get(SALES, "/api/documents/" + entry).status()).isIn(403, 404);
    assertThat(api.get(SALES, "/api/search?q=" + entry).ok().body()).isEmpty();
    assertThat(api.get(SALES, "/api/documents?kind=JOURNAL").body().path("rows")).isEmpty();
  }

  @Test
  void errorsAreProblemsWithoutATrace() {
    var missing = api.get(OWNER, "/api/documents/INV-1999-0001").refused(404, "not_found");
    assertThat(missing.headers().firstValue("content-type").orElseThrow())
        .startsWith("application/problem+json");
    var broken = api.post(OWNER, "/api/sales/orders", "{ this is not json");
    assertThat(broken.status()).isEqualTo(400);
    var empty = api.post(OWNER, "/api/sales/orders", "{}").refused(422, "invalid");
    assertThat(empty.body().path("fields").path("customerId").asString()).isNotBlank();
    var words = api.get(OWNER, "/api/stock/products/one");
    assertThat(words.status()).isEqualTo(400);
    for (var answer : List.of(missing, broken, empty, words)) {
      assertThat(answer.body().toString())
          .doesNotContain("Exception", "app.mizan", "org.spring", "at line");
      assertThat(answer.body().path("status").asInt()).isEqualTo(answer.status());
    }
  }

  @Test
  void aRequestThatIsFarTooLongIsNotRead() {
    String note = "x".repeat(1_100_000);
    assertThat(api.post(OWNER, "/api/sales/orders", "{\"note\":\"" + note + "\"}").status())
        .isEqualTo(400);
  }

  @Test
  void theBrowserIsToldToBeStrict() {
    var headers = api.get(OWNER, "/api/company").ok().headers();
    assertThat(headers.firstValue("x-content-type-options")).contains("nosniff");
    assertThat(headers.firstValue("x-frame-options")).contains("DENY");
    assertThat(headers.firstValue("content-security-policy").orElse(""))
        .contains("default-src 'self'");
    assertThat(headers.firstValue("cache-control").orElse("")).contains("no-store");
  }

  private Api.Answer call(Role role, String address) {
    String[] parts = address.split(" ");
    return parts[0].equals("GET") ? api.get(role, parts[1]) : api.post(role, parts[1], BODY);
  }
}
