package app.mizan.shared;

public enum Permission {
  /** Quotations, orders, deliveries, invoices and customers. */
  SALES_READ,
  /** Quotations and sales orders. */
  SALES_WRITE,
  /** Tax invoices, receipts and credit notes. */
  INVOICE_WRITE,
  /** Purchase orders, goods receipts, bills and suppliers. */
  PURCHASE_READ,
  /** Purchase orders. */
  PURCHASE_WRITE,
  /** Supplier bills and payments. */
  BILL_WRITE,
  STOCK_READ,
  /** Deliveries, goods receipts, transfers and counts. */
  STOCK_WRITE,
  LEDGER_READ,
  /** Journals, closing a month, VAT returns. */
  LEDGER_WRITE,
  PEOPLE_READ,
  PEOPLE_WRITE,
  AUDIT_READ
}
