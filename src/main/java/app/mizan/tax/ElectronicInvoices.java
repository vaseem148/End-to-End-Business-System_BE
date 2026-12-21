package app.mizan.tax;

import app.mizan.shared.BusinessRule;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Invoices and credit notes as UBL, made from the documents whenever somebody asks for one. */
@Service
public class ElectronicInvoices {
  /**
   * @param complete all findings are fine; the file can be made without that as well
   * @param customerId whose details to complete when something about the buyer is missing
   */
  public record ElectronicInvoice(
      String number,
      String fileName,
      long customerId,
      String xml,
      boolean complete,
      List<InvoiceFacts.Finding> findings) {}

  private static final String HEAD =
      """
      select %s as credit_note, d.number, d.doc_date as date, %s as due_date, o.number as order_no, g.number as delivery_no,
             g.doc_date as delivered_on, %s, p.id as buyer_id, d.id, d.net, d.vat, d.total
      from %s
        join sales_order o on o.id = i.order_id
        join delivery g on g.id = i.delivery_id
        join party p on p.id = d.customer_id
      where d.number = :number
      """;

  private static final String INVOICE =
      HEAD.formatted(
          "false",
          "d.due_date",
          "null::text as invoice, null::date as invoiced_on, null::text as reason",
          "invoice d join invoice i on i.id = d.id");

  private static final String CREDIT_NOTE =
      HEAD.formatted(
          "true",
          "null::date",
          "i.number as invoice, i.doc_date as invoiced_on, d.reason",
          "credit_note d join invoice i on i.id = d.invoice_id");

  private static final String LINES =
      """
      select p.sku, p.name_en as name, p.unit, l.qty, l.unit_price, l.vat_bp, l.net, l.vat
      from invoice_line l join product p on p.id = l.product_id where l.invoice_id = :id order by l.line_no
      """;

  private static final String CREDITED_LINES =
      """
      select p.sku, p.name_en as name, p.unit, l.qty, i.unit_price, i.vat_bp, l.net, l.vat
      from credit_note_line l join invoice_line i on i.id = l.invoice_line_id join product p on p.id = l.product_id
      where l.credit_note_id = :id order by l.line_no
      """;

  private final JdbcClient db;

  ElectronicInvoices(JdbcClient db) {
    this.db = db;
  }

  @Transactional(readOnly = true)
  public ElectronicInvoice of(String number) {
    InvoiceFacts facts = facts(number);
    var findings = facts.findings();
    return new ElectronicInvoice(
        number,
        number + ".xml",
        facts.buyer().id(),
        UblWriter.write(facts),
        findings.stream().allMatch(InvoiceFacts.Finding::ok),
        findings);
  }

  private InvoiceFacts facts(String number) {
    record Head(
        boolean creditNote,
        LocalDate date,
        @Nullable LocalDate dueDate,
        String orderNo,
        String deliveryNo,
        LocalDate deliveredOn,
        @Nullable String invoice,
        @Nullable LocalDate invoicedOn,
        @Nullable String reason,
        long buyerId,
        long id,
        long net,
        long vat,
        long total) {}
    boolean creditNote = number.startsWith("CN-");
    Head h =
        db.sql(creditNote ? CREDIT_NOTE : INVOICE)
            .param("number", number)
            .query(Head.class)
            .optional()
            .orElseThrow(() -> BusinessRule.notFound(number));
    var seller =
        db.sql(
                "select name_en as name, trn, trade_licence, address_en as address, emirate, phone, iban from company")
            .query(InvoiceFacts.Seller.class)
            .single();
    var buyer =
        db.sql(
                "select id, name_en as name, trn, address, emirate, country, export, phone, email from party where id = :id")
            .param("id", h.buyerId())
            .query(InvoiceFacts.Buyer.class)
            .single();
    var lines =
        db.sql(creditNote ? CREDITED_LINES : LINES)
            .param("id", h.id())
            .query(InvoiceFacts.Line.class)
            .list();
    return new InvoiceFacts(
        h.creditNote(),
        number,
        h.date(),
        h.dueDate(),
        h.orderNo(),
        h.deliveryNo(),
        h.deliveredOn(),
        h.invoice() == null
            ? null
            : new InvoiceFacts.CreditOf(h.invoice(), h.invoicedOn(), h.reason()),
        seller,
        buyer,
        lines,
        h.net(),
        h.vat(),
        h.total());
  }
}
