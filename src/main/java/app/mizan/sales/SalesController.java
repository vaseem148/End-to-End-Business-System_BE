package app.mizan.sales;

import app.mizan.ledger.Commands;
import app.mizan.shared.Reason;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sales")
@Tag(name = "Sales")
class SalesController {
  private final Quotations quotations;
  private final Orders orders;
  private final Invoices invoices;
  private final Commands commands;

  SalesController(Quotations quotations, Orders orders, Invoices invoices, Commands commands) {
    this.quotations = quotations;
    this.orders = orders;
    this.invoices = invoices;
    this.commands = commands;
  }

  @PostMapping("/quotations")
  @PreAuthorize("hasAuthority('SALES_WRITE')")
  Commands.Done quote(@Valid @RequestBody Quotations.CreateQuotation command) {
    return commands.run(false, () -> quotations.create(command));
  }

  @PostMapping("/quotations/{number}/accept")
  @PreAuthorize("hasAuthority('SALES_WRITE')")
  Commands.Done accept(@PathVariable String number) {
    return commands.run(false, () -> quotations.accept(number));
  }

  @PostMapping("/quotations/{number}/decline")
  @PreAuthorize("hasAuthority('SALES_WRITE')")
  Commands.Done decline(@PathVariable String number) {
    return commands.run(false, () -> quotations.decline(number));
  }

  @PostMapping("/orders")
  @PreAuthorize("hasAuthority('SALES_WRITE')")
  Commands.Done order(@Valid @RequestBody Orders.CreateOrder command) {
    return commands.run(false, () -> orders.create(command));
  }

  @PostMapping("/orders/{number}/confirm")
  @PreAuthorize("hasAuthority('SALES_WRITE')")
  Commands.Done confirm(@PathVariable String number) {
    return commands.run(false, () -> orders.confirm(number));
  }

  @PostMapping("/orders/{number}/approve")
  @PreAuthorize("hasAuthority('INVOICE_WRITE')")
  Commands.Done approveSalesOrder(@PathVariable String number) {
    return commands.run(false, () -> orders.approve(number));
  }

  @PostMapping("/orders/{number}/reject")
  @PreAuthorize("hasAuthority('INVOICE_WRITE')")
  Commands.Done rejectSalesOrder(@PathVariable String number, @Valid @RequestBody Reason command) {
    return commands.run(false, () -> orders.reject(number, command));
  }

  @PostMapping("/orders/{number}/cancel")
  @PreAuthorize("hasAuthority('SALES_WRITE')")
  Commands.Done cancelSalesOrder(@PathVariable String number, @Valid @RequestBody Reason command) {
    return commands.run(false, () -> orders.cancel(number, command));
  }

  @PostMapping("/orders/{number}/deliver")
  @PreAuthorize("hasAuthority('STOCK_WRITE')")
  Commands.Done deliver(
      @PathVariable String number,
      @Valid @RequestBody Orders.Deliver command,
      @RequestParam(defaultValue = "false") boolean preview) {
    return commands.run(preview, () -> orders.deliver(number, command));
  }

  @PostMapping("/deliveries/{number}/invoice")
  @PreAuthorize("hasAuthority('INVOICE_WRITE')")
  Commands.Done invoice(
      @PathVariable String number,
      @Valid @RequestBody Invoices.InvoiceDelivery command,
      @RequestParam(defaultValue = "false") boolean preview) {
    return commands.run(preview, () -> invoices.invoice(number, command));
  }

  @PostMapping("/receipts")
  @PreAuthorize("hasAuthority('INVOICE_WRITE')")
  Commands.Done receiveMoney(
      @Valid @RequestBody Invoices.RecordReceipt command,
      @RequestParam(defaultValue = "false") boolean preview) {
    return commands.run(preview, () -> invoices.receive(command));
  }

  @PostMapping("/invoices/{number}/credit")
  @PreAuthorize("hasAuthority('INVOICE_WRITE')")
  Commands.Done credit(
      @PathVariable String number,
      @Valid @RequestBody Invoices.CreditInvoice command,
      @RequestParam(defaultValue = "false") boolean preview) {
    return commands.run(preview, () -> invoices.credit(number, command));
  }
}
