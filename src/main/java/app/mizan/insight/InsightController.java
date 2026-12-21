package app.mizan.insight;

import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@Tag(name = "Reading")
class InsightController {
  private final Dashboard dashboard;
  private final Documents documents;
  private final DocumentReader reader;
  private final Catalog catalog;
  private final Reports reports;
  private final Checks checks;
  private final Search search;
  private final AuditLog audit;

  InsightController(
      Dashboard dashboard,
      Documents documents,
      DocumentReader reader,
      Catalog catalog,
      Reports reports,
      Checks checks,
      Search search,
      AuditLog audit) {
    this.dashboard = dashboard;
    this.documents = documents;
    this.reader = reader;
    this.catalog = catalog;
    this.reports = reports;
    this.checks = checks;
    this.search = search;
    this.audit = audit;
  }

  @GetMapping("/dashboard")
  Dashboard.DashboardView dashboard() {
    return dashboard.view();
  }

  @GetMapping("/company")
  Catalog.CompanyView company() {
    return catalog.company();
  }

  @GetMapping("/search")
  List<Search.Hit> search(@RequestParam String q) {
    return search.find(q);
  }

  /** Lists only the kinds that the role may read, whatever is asked for. */
  @GetMapping("/documents")
  Documents.Page documents(
      @RequestParam(required = false) List<DocumentKind> kind,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) Long party,
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "1") int page) {
    return documents.list(kind, status, party, q, page);
  }

  @GetMapping("/documents/{number}")
  DocumentView document(@PathVariable String number) {
    return reader.read(number);
  }

  @GetMapping("/customers")
  @PreAuthorize("hasAuthority('SALES_READ')")
  List<Catalog.PartyRow> customers() {
    return catalog.customers();
  }

  @GetMapping("/suppliers")
  @PreAuthorize("hasAuthority('PURCHASE_READ')")
  List<Catalog.PartyRow> suppliers() {
    return catalog.suppliers();
  }

  @GetMapping("/stock/warehouses")
  @PreAuthorize("hasAuthority('STOCK_READ')")
  List<Catalog.WarehouseRow> warehouses() {
    return catalog.warehouses();
  }

  @GetMapping("/stock/products")
  @PreAuthorize("hasAuthority('STOCK_READ')")
  List<Catalog.ProductRow> products() {
    return catalog.products();
  }

  @GetMapping("/stock/products/{id}")
  @PreAuthorize("hasAuthority('STOCK_READ')")
  Catalog.ProductPage product(@PathVariable long id) {
    return catalog.product(id);
  }

  @GetMapping("/stock/low")
  @PreAuthorize("hasAuthority('STOCK_READ')")
  List<Catalog.Suggestion> lowStock() {
    return catalog.lowStock();
  }

  @GetMapping("/people/employees")
  @PreAuthorize("hasAuthority('PEOPLE_READ')")
  List<Catalog.EmployeeRow> employees() {
    return catalog.employees();
  }

  @GetMapping("/reports/accounts")
  @PreAuthorize("hasAuthority('LEDGER_READ')")
  List<Reports.AccountInfo> accounts() {
    return reports.accounts();
  }

  @GetMapping("/reports/accounts/{code}")
  @PreAuthorize("hasAuthority('LEDGER_READ')")
  Reports.AccountPage account(
      @PathVariable String code,
      @RequestParam(required = false) LocalDate from,
      @RequestParam(required = false) LocalDate to) {
    return reports.account(code, from, to);
  }

  @GetMapping("/reports/trial-balance")
  @PreAuthorize("hasAuthority('LEDGER_READ')")
  Reports.TrialBalance trialBalance(
      @RequestParam(required = false) LocalDate from,
      @RequestParam(required = false) LocalDate to) {
    return reports.trialBalance(from, to);
  }

  @GetMapping("/reports/profit-and-loss")
  @PreAuthorize("hasAuthority('LEDGER_READ')")
  Reports.ProfitAndLoss profitAndLoss(@RequestParam(defaultValue = "7") int months) {
    return reports.profitAndLoss(months);
  }

  @GetMapping("/reports/balance-sheet")
  @PreAuthorize("hasAuthority('LEDGER_READ')")
  Reports.BalanceSheet balanceSheet(@RequestParam(required = false) LocalDate at) {
    return reports.balanceSheet(at);
  }

  @GetMapping("/reports/receivables")
  @PreAuthorize("hasAuthority('INVOICE_WRITE')")
  Reports.Aged receivables() {
    return reports.receivables();
  }

  @GetMapping("/reports/payables")
  @PreAuthorize("hasAuthority('BILL_WRITE')")
  Reports.Aged payables() {
    return reports.payables();
  }

  @GetMapping("/reports/checks")
  @PreAuthorize("hasAuthority('LEDGER_READ')")
  List<Checks.Check> checks() {
    return checks.all();
  }

  @GetMapping("/audit")
  @PreAuthorize("hasAuthority('AUDIT_READ')")
  AuditLog.AuditPage audit(
      @RequestParam(required = false) String ref,
      @RequestParam(required = false) String entity,
      @RequestParam(required = false) Long actor,
      @RequestParam(defaultValue = "1") int page) {
    return audit.list(ref, entity, actor, page);
  }
}
