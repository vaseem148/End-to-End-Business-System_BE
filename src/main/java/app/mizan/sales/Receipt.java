package app.mizan.sales;

import app.mizan.ledger.MoneyMethod;
import app.mizan.shared.BusinessClock;
import app.mizan.shared.Document;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.JoinColumn;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

@Entity
class Receipt extends Document {
  long customerId;

  @Enumerated(EnumType.STRING)
  MoneyMethod method;

  String reference;
  long amount;

  @ElementCollection
  @CollectionTable(name = "receipt_allocation", joinColumns = @JoinColumn(name = "receipt_id"))
  Set<Allocation> allocations = new HashSet<>();

  protected Receipt() {}

  Receipt(Invoices.RecordReceipt command, long amount, LocalDate date, BusinessClock clock) {
    super(date, clock);
    this.customerId = command.customerId();
    this.method = command.method();
    this.reference = command.reference();
    this.amount = amount;
  }

  @Embeddable
  record Allocation(long invoiceId, long amount) {}
}
