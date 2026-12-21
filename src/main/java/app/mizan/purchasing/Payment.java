package app.mizan.purchasing;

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
class Payment extends Document {
  long supplierId;

  @Enumerated(EnumType.STRING)
  MoneyMethod method;

  String reference;
  long amount;

  @ElementCollection
  @CollectionTable(name = "payment_allocation", joinColumns = @JoinColumn(name = "payment_id"))
  Set<Allocation> allocations = new HashSet<>();

  protected Payment() {}

  Payment(Bills.PaySupplier command, long amount, LocalDate date, BusinessClock clock) {
    super(date, clock);
    this.supplierId = command.supplierId();
    this.method = command.method();
    this.reference = command.reference();
    this.amount = amount;
  }

  @Embeddable
  record Allocation(long billId, long amount) {}
}
