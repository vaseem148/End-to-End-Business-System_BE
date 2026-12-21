package app.mizan.shared;

import static app.mizan.shared.Permission.*;

import java.util.EnumSet;
import java.util.Set;

public enum Role {
  OWNER(Long.MAX_VALUE, EnumSet.allOf(Permission.class)),
  SALES(0, EnumSet.of(SALES_READ, SALES_WRITE, STOCK_READ)),
  BUYER(5_000_00, EnumSet.of(PURCHASE_READ, PURCHASE_WRITE, STOCK_READ)),
  ACCOUNTANT(
      25_000_00,
      EnumSet.of(
          SALES_READ,
          INVOICE_WRITE,
          PURCHASE_READ,
          BILL_WRITE,
          STOCK_READ,
          LEDGER_READ,
          LEDGER_WRITE,
          PEOPLE_READ,
          PEOPLE_WRITE,
          AUDIT_READ)),
  WAREHOUSE(0, EnumSet.of(SALES_READ, PURCHASE_READ, STOCK_READ, STOCK_WRITE));

  private final long approvalLimit;
  private final Set<Permission> permissions;

  Role(long approvalLimit, Set<Permission> permissions) {
    this.approvalLimit = approvalLimit;
    this.permissions = permissions;
  }

  /** The largest order, VAT included, that this role may approve. */
  public long approvalLimit() {
    return approvalLimit;
  }

  public boolean can(Permission permission) {
    return permissions.contains(permission);
  }

  public Set<Permission> permissions() {
    return Set.copyOf(permissions);
  }
}
