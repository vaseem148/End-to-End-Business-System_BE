package app.mizan.insight;

import app.mizan.shared.Permission;
import java.util.Arrays;
import java.util.List;

/** Every kind of document, told apart by the letters in front of its number. */
public enum DocumentKind {
  QUOTATION("QT", "quotation", Permission.SALES_READ),
  SALES_ORDER("SO", "sales_order", Permission.SALES_READ),
  DELIVERY("DN", "delivery", Permission.SALES_READ),
  INVOICE("INV", "invoice", Permission.SALES_READ),
  RECEIPT("RC", "receipt", Permission.SALES_READ),
  CREDIT_NOTE("CN", "credit_note", Permission.SALES_READ),
  PURCHASE_ORDER("PO", "purchase_order", Permission.PURCHASE_READ),
  GOODS_RECEIPT("GR", "goods_receipt", Permission.PURCHASE_READ),
  BILL("BILL", "bill", Permission.PURCHASE_READ),
  PAYMENT("PAY", "payment", Permission.PURCHASE_READ),
  TRANSFER("TR", "stock_transfer", Permission.STOCK_READ),
  STOCK_COUNT("SC", "stock_count", Permission.STOCK_READ),
  PAYROLL("PR", "payroll_run", Permission.PEOPLE_READ),
  VAT_RETURN("VAT", "vat_return", Permission.LEDGER_READ),
  JOURNAL("JE", "journal_entry", Permission.LEDGER_READ);

  private final String prefix;
  private final String table;
  private final Permission readable;

  DocumentKind(String prefix, String table, Permission readable) {
    this.prefix = prefix;
    this.table = table;
    this.readable = readable;
  }

  String table() {
    return table;
  }

  Permission readable() {
    return readable;
  }

  static DocumentKind ofNumber(String number) {
    String prefix = number.contains("-") ? number.substring(0, number.indexOf('-')) : number;
    return Arrays.stream(values()).filter(k -> k.prefix.equals(prefix)).findFirst().orElse(null);
  }

  static List<String> readableBy(app.mizan.shared.Role role) {
    return Arrays.stream(values()).filter(k -> role.can(k.readable)).map(Enum::name).toList();
  }
}
