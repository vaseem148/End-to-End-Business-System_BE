package app.mizan.insight;

import app.mizan.insight.DocumentView.LineView;
import app.mizan.insight.DocumentView.PartyView;
import app.mizan.insight.DocumentView.PersonView;
import app.mizan.insight.DocumentView.SalaryView;
import app.mizan.insight.DocumentView.ShareView;
import app.mizan.insight.DocumentView.StepView;
import app.mizan.insight.DocumentView.WarehouseView;
import app.mizan.ledger.Ledger;
import app.mizan.purchasing.Bills;
import app.mizan.purchasing.ThreeWayMatch;
import app.mizan.shared.Actor;
import app.mizan.shared.BusinessRule;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Puts one document together: head, lines, trail, entries, and what can be done with it. */
@Service
public class DocumentReader {
  private static final String PRICED = "l.unit_price, l.vat_bp, l.net, l.vat";

  private static final String UNPRICED =
      "null::bigint as unit_price, null::int as vat_bp, null::bigint as net, null::bigint as vat";

  private final JdbcClient db;
  private final Ledger ledger;
  private final Bills bills;
  private final JsonMapper json;

  DocumentReader(JdbcClient db, Ledger ledger, Bills bills, JsonMapper json) {
    this.db = db;
    this.json = json;
    this.ledger = ledger;
    this.bills = bills;
  }

  private record Head(
      long id,
      LocalDate date,
      LocalDate dueDate,
      String status,
      Long partyId,
      Long warehouseId,
      Long total,
      Long open,
      long createdBy,
      java.time.Instant createdAt,
      String parent) {}

  /** The columns that only some kinds have, by the first name that this kind uses. */
  private record Extra(JsonNode row) {
    String text(String... names) {
      for (String name : names) if (row.hasNonNull(name)) return row.get(name).asString();
      return null;
    }

    Long number(String... names) {
      for (String name : names) if (row.hasNonNull(name)) return row.get(name).asLong();
      return null;
    }
  }

  @Transactional
  public DocumentView read(String number) {
    DocumentKind kind = DocumentKind.ofNumber(number);
    if (kind == null) throw BusinessRule.notFound(number);
    Actor actor = Actor.current();
    actor.require(kind.readable());
    Head head =
        db.sql(
                """
                select t.id, d.doc_date as date, d.due_date, d.status, d.party_id, d.warehouse_id, d.total, d.open,
                       d.created_by, d.created_at, d.parent
                from document d join %s t on t.number = d.number where d.kind = :kind and d.number = :number
                """
                    .formatted(kind.table()))
            .param("kind", kind.name())
            .param("number", number)
            .query(Head.class)
            .optional()
            .orElseThrow(() -> BusinessRule.notFound(number));
    var extra =
        new Extra(
            json.readTree(
                db.sql(
                        "select to_jsonb(d)::text from %s d where d.id = :id"
                            .formatted(kind.table()))
                    .param("id", head.id())
                    .query(String.class)
                    .single()));
    String counterpart = kind == DocumentKind.JOURNAL ? counterpart(head.id()) : null;
    List<LineView> lines = lines(kind, head);
    List<ThreeWayMatch.Difference> differences =
        kind == DocumentKind.BILL && head.status().equals("HELD")
            ? bills.differences(number)
            : List.of();
    var facts =
        new AllowedActions.Facts(
            kind,
            head.status(),
            head.createdBy(),
            zero(head.total()),
            zero(head.open()),
            lines.stream()
                .anyMatch(l ->
                    kind == DocumentKind.PURCHASE_ORDER
                        ? l.billed() < l.qty()
                        : l.done() != null && l.done() < l.qty()),
            differences.stream().anyMatch(d -> d.reason() == ThreeWayMatch.Reason.QUANTITY),
            kind == DocumentKind.JOURNAL && head.parent() == null && counterpart == null);
    return new DocumentView(
        kind,
        number,
        head.date(),
        head.dueDate(),
        head.status(),
        party(head.partyId()),
        warehouse(head.warehouseId()),
        warehouse(extra.number("to_id")),
        head.parent(),
        counterpart != null ? counterpart : extra.text("reference"),
        extra.text("method"),
        extra.text("note", "memo"),
        extra.text("reason"),
        extra.row().hasNonNull("restocked") ? extra.row().get("restocked").asBoolean() : null,
        date(extra.text("month", "period_start")),
        person(head.createdBy()),
        head.createdAt(),
        person(extra.number("approved_by", "decided_by")),
        extra.text("approved_at") == null
            ? null
            : OffsetDateTime.parse(extra.text("approved_at")).toInstant(),
        extra.number("net"),
        extra.number("vat"),
        head.total(),
        head.open(),
        extra.number("paid", "received", "refunded"),
        extra.number("credited", "applied"),
        lines,
        kind == DocumentKind.PAYROLL ? salaries(head.id()) : List.of(),
        shares(kind, head.id()),
        differences,
        trail(kind, head.id()),
        ledger.entriesOf(number),
        AllowedActions.of(facts, actor));
  }

  /** The entry that reverses this one, or the one that it reverses. */
  private String counterpart(long entry) {
    return db.sql(
            """
            select r.number from journal_entry e
              join journal_entry r on r.id = e.reverses_id or r.reverses_id = e.id
            where e.id = :id
            """)
        .param("id", entry)
        .query(String.class)
        .optional()
        .orElse(null);
  }

  private static LocalDate date(String text) {
    return text == null ? null : LocalDate.parse(text);
  }

  private List<LineView> lines(DocumentKind kind, Head head) {
    return switch (kind) {
      case QUOTATION ->
          lines(
              "quotation_line",
              "quotation_id",
              PRICED,
              "null",
              "null",
              "null",
              "null",
              "null",
              head);
      case SALES_ORDER ->
          lines(
              "sales_order_line",
              "order_id",
              PRICED,
              "l.delivered",
              "l.reserved",
              "null",
              List.of("DRAFT", "WAITING").contains(head.status())
                  ? "coalesce((select on_hand - s.reserved from stock_level s where s.product_id = l.product_id and s.warehouse_id = "
                      + head.warehouseId()
                      + "), 0)"
                  : "null",
              "null",
              head);
      case DELIVERY ->
          lines(
              "delivery_line",
              "delivery_id",
              UNPRICED,
              "null",
              "null",
              "null",
              "null",
              "l.cost",
              head);
      case INVOICE ->
          lines(
              "invoice_line",
              "invoice_id",
              PRICED,
              "l.credited",
              "null",
              "null",
              "null",
              "l.cost",
              head);
      case CREDIT_NOTE ->
          lines(
              "credit_note_line",
              "credit_note_id",
              "(select i.unit_price from invoice_line i where i.id = l.invoice_line_id) as unit_price,"
                  + " (select i.vat_bp from invoice_line i where i.id = l.invoice_line_id) as vat_bp, l.net, l.vat",
              "null",
              "null",
              "null",
              "null",
              "l.cost",
              head);
      case PURCHASE_ORDER ->
          lines(
              "purchase_order_line",
              "order_id",
              PRICED,
              "l.received",
              "null",
              "l.billed",
              "null",
              "null",
              head);
      case GOODS_RECEIPT ->
          lines(
              "goods_receipt_line",
              "receipt_id",
              UNPRICED,
              "null",
              "null",
              "null",
              "null",
              "l.value",
              head);
      case BILL ->
          lines("bill_line", "bill_id", PRICED, "null", "null", "null", "null", "null", head);
      case TRANSFER ->
          lines(
              "stock_transfer_line",
              "transfer_id",
              UNPRICED,
              "null",
              "null",
              "null",
              "null",
              "null",
              head);
      case STOCK_COUNT ->
          lines(
              "(select *, counted as qty from stock_count_line)",
              "count_id",
              UNPRICED,
              "null",
              "null",
              "null",
              "null",
              "l.value",
              head);
      default -> List.of();
    };
  }

  private List<LineView> lines(
      String table,
      String parent,
      String prices,
      String done,
      String reserved,
      String billed,
      String free,
      String value,
      Head head) {
    String expected = table.contains("stock_count_line") ? "l.expected" : "null::int";
    return db.sql(
            """
            select l.product_id, p.sku, p.name_en, p.name_ar, p.unit, l.qty, %s,
                   %s::int as done, %s::int as reserved, %s::int as billed, %s::int as free,
                   %s as expected, %s::bigint as value
            from %s l join product p on p.id = l.product_id where l.%s = :id order by l.line_no
            """
                .formatted(prices, done, reserved, billed, free, expected, value, table, parent))
        .param("id", head.id())
        .query(LineView.class)
        .list();
  }

  private List<SalaryView> salaries(long run) {
    return db.sql(
            """
            select l.employee_id, e.code, e.name_en, e.name_ar, l.basic, l.housing, l.transport,
                   l.additions, l.unpaid_days, l.deductions, l.net, l.gratuity
            from payroll_line l join employee e on e.id = l.employee_id where l.run_id = :id order by l.line_no
            """)
        .param("id", run)
        .query(SalaryView.class)
        .list();
  }

  private List<ShareView> shares(DocumentKind kind, long id) {
    String sql =
        switch (kind) {
          case RECEIPT ->
              "select i.number, a.amount, i.total, i.open from receipt_allocation a join invoice i on i.id = a.invoice_id where a.receipt_id = :id order by i.id";
          case PAYMENT ->
              "select b.number, a.amount, b.total, b.open from payment_allocation a join bill b on b.id = a.bill_id where a.payment_id = :id order by b.id";
          case INVOICE ->
              "select r.number, a.amount, r.amount as total, 0::bigint as open from receipt_allocation a join receipt r on r.id = a.receipt_id where a.invoice_id = :id order by r.id";
          case BILL ->
              "select p.number, a.amount, p.amount as total, 0::bigint as open from payment_allocation a join payment p on p.id = a.payment_id where a.bill_id = :id order by p.id";
          default -> null;
        };
    return sql == null ? List.of() : db.sql(sql).param("id", id).query(ShareView.class).list();
  }

  /** The whole flow around the order that this document belongs to, in the order of the work. */
  private List<StepView> trail(DocumentKind kind, long id) {
    String orders =
        switch (kind) {
          case QUOTATION -> "select id from sales_order where quotation_id = :id";
          case SALES_ORDER, PURCHASE_ORDER -> "select cast(:id as bigint)";
          case DELIVERY -> "select order_id from delivery where id = :id";
          case INVOICE -> "select order_id from invoice where id = :id";
          case CREDIT_NOTE ->
              "select order_id from invoice where id = (select invoice_id from credit_note where id = :id)";
          case RECEIPT ->
              "select order_id from invoice where id in (select invoice_id from receipt_allocation where receipt_id = :id)";
          case GOODS_RECEIPT -> "select order_id from goods_receipt where id = :id";
          case BILL -> "select order_id from bill where id = :id";
          case PAYMENT ->
              "select order_id from bill where id in (select bill_id from payment_allocation where payment_id = :id)";
          default -> null;
        };
    if (orders == null) return List.of();
    boolean buying =
        List.of(
                DocumentKind.PURCHASE_ORDER,
                DocumentKind.GOODS_RECEIPT,
                DocumentKind.BILL,
                DocumentKind.PAYMENT)
            .contains(kind);
    // A receipt may pay for many orders. Its trail shows them, but not the other receipts of
    // theirs.
    String money =
        switch (kind) {
          case RECEIPT -> "select number from receipt where id = :id";
          case PAYMENT -> "select number from payment where id = :id";
          default ->
              buying
                  ? "select p.number from payment p join payment_allocation a on a.payment_id = p.id join bill b on b.id = a.bill_id where b.order_id in (select * from o)"
                  : "select r.number from receipt r join receipt_allocation a on a.receipt_id = r.id join invoice i on i.id = a.invoice_id where i.order_id in (select * from o)";
        };
    String numbers =
        buying
            ? """
            select number from purchase_order where id in (select * from o)
            union select number from goods_receipt where order_id in (select * from o)
            union select number from bill where order_id in (select * from o)
            union\s\
            """
                + money
            : """
            select number from quotation where id in (select quotation_id from sales_order where id in (select * from o))
            union select number from sales_order where id in (select * from o)
            union select number from delivery where order_id in (select * from o)
            union select number from invoice where order_id in (select * from o)
            union select c.number from credit_note c join invoice i on i.id = c.invoice_id where i.order_id in (select * from o)
            union\s\
            """
                + money
                + (kind == DocumentKind.QUOTATION
                    ? " union select number from quotation where id = :id"
                    : "");
    return db.sql(
            """
            with o as (%s), n as (%s)
            select kind, number, doc_date as date, status, total from document
            where number in (select number from n) order by created_at, number
            """
                .formatted(orders, numbers))
        .param("id", id)
        .query(StepView.class)
        .list();
  }

  private PartyView party(Long id) {
    if (id == null) return null;
    return db.sql(
            """
            select id, kind, code, name_en, name_ar, trn, emirate, export, address, phone, terms_days, credit_limit
            from party where id = :id
            """)
        .param("id", id)
        .query(PartyView.class)
        .single();
  }

  private WarehouseView warehouse(Long id) {
    if (id == null) return null;
    return db.sql("select id, code, name_en, name_ar, emirate from warehouse where id = :id")
        .param("id", id)
        .query(WarehouseView.class)
        .single();
  }

  private PersonView person(Long id) {
    if (id == null) return null;
    return db.sql("select id, name_en, name_ar, role from app_user where id = :id")
        .param("id", id)
        .query(PersonView.class)
        .single();
  }

  private static long zero(Long value) {
    return value == null ? 0 : value;
  }
}
