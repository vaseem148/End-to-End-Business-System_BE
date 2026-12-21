package app.mizan.purchasing;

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
@RequestMapping("/api/purchasing")
@Tag(name = "Purchasing")
class PurchasingController {
  private final PurchaseOrders orders;
  private final Bills bills;
  private final Commands commands;

  PurchasingController(PurchaseOrders orders, Bills bills, Commands commands) {
    this.orders = orders;
    this.bills = bills;
    this.commands = commands;
  }

  @PostMapping("/orders")
  @PreAuthorize("hasAuthority('PURCHASE_WRITE')")
  Commands.Done orderGoods(@Valid @RequestBody PurchaseOrders.CreatePurchaseOrder command) {
    return commands.run(false, () -> orders.create(command));
  }

  /** The limit of the role and the four-eyes rule are checked with the order in hand. */
  @PostMapping("/orders/{number}/approve")
  @PreAuthorize("hasAuthority('PURCHASE_READ')")
  Commands.Done approvePurchaseOrder(@PathVariable String number) {
    return commands.run(false, () -> orders.approve(number));
  }

  @PostMapping("/orders/{number}/reject")
  @PreAuthorize("hasAuthority('PURCHASE_READ')")
  Commands.Done rejectPurchaseOrder(
      @PathVariable String number, @Valid @RequestBody Reason command) {
    return commands.run(false, () -> orders.reject(number, command));
  }

  @PostMapping("/orders/{number}/cancel")
  @PreAuthorize("hasAuthority('PURCHASE_WRITE')")
  Commands.Done cancelPurchaseOrder(
      @PathVariable String number, @Valid @RequestBody Reason command) {
    return commands.run(false, () -> orders.cancel(number, command));
  }

  @PostMapping("/orders/{number}/receive")
  @PreAuthorize("hasAuthority('STOCK_WRITE')")
  Commands.Done receiveGoods(
      @PathVariable String number,
      @Valid @RequestBody PurchaseOrders.ReceiveGoods command,
      @RequestParam(defaultValue = "false") boolean preview) {
    return commands.run(preview, () -> orders.receive(number, command));
  }

  @PostMapping("/orders/{number}/bill")
  @PreAuthorize("hasAuthority('BILL_WRITE')")
  Commands.Done enterBill(
      @PathVariable String number,
      @Valid @RequestBody Bills.EnterBill command,
      @RequestParam(defaultValue = "false") boolean preview) {
    return commands.run(preview, () -> bills.enter(number, command));
  }

  @PostMapping("/bills/{number}/match")
  @PreAuthorize("hasAuthority('BILL_WRITE')")
  Commands.Done matchBill(@PathVariable String number) {
    return commands.run(false, () -> bills.matchAgain(number));
  }

  @PostMapping("/bills/{number}/accept")
  @PreAuthorize("hasAuthority('BILL_WRITE')")
  Commands.Done acceptBill(@PathVariable String number, @Valid @RequestBody Reason command) {
    return commands.run(false, () -> bills.acceptDifference(number, command));
  }

  @PostMapping("/bills/{number}/reject")
  @PreAuthorize("hasAuthority('BILL_WRITE')")
  Commands.Done rejectBill(@PathVariable String number, @Valid @RequestBody Reason command) {
    return commands.run(false, () -> bills.reject(number, command));
  }

  @PostMapping("/payments")
  @PreAuthorize("hasAuthority('BILL_WRITE')")
  Commands.Done pay(
      @Valid @RequestBody Bills.PaySupplier command,
      @RequestParam(defaultValue = "false") boolean preview) {
    return commands.run(preview, () -> bills.pay(command));
  }
}
