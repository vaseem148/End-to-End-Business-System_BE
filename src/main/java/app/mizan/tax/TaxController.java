package app.mizan.tax;

import app.mizan.ledger.Commands;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tax")
@Tag(name = "Tax")
class TaxController {
  private final VatReturns returns;
  private final ElectronicInvoices electronicInvoices;
  private final Commands commands;

  TaxController(VatReturns returns, ElectronicInvoices electronicInvoices, Commands commands) {
    this.returns = returns;
    this.electronicInvoices = electronicInvoices;
    this.commands = commands;
  }

  /** An invoice or a credit note as UBL, with what a receiver would find missing in it. */
  @GetMapping("/electronic-invoices/{number}")
  @PreAuthorize("hasAuthority('SALES_READ')")
  ElectronicInvoices.ElectronicInvoice electronicInvoice(@PathVariable String number) {
    return electronicInvoices.of(number);
  }

  @GetMapping("/vat-returns")
  @PreAuthorize("hasAuthority('LEDGER_READ')")
  List<VatReturns.Return> vatReturns() {
    return returns.all();
  }

  @PostMapping("/vat-returns/{quarter}/file")
  @PreAuthorize("hasAuthority('LEDGER_WRITE')")
  Commands.Done fileVatReturn(@PathVariable LocalDate quarter) {
    return commands.run(false, () -> returns.file(quarter));
  }
}
