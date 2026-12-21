package app.mizan.insight;

import app.mizan.shared.BusinessClock;
import app.mizan.shared.BusinessRule;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Products, stock, customers, suppliers and employees, as the screens show them. */
@Service
@Transactional(readOnly = true)
public class Catalog {
  private final JdbcClient db;
  private final BusinessClock clock;

  Catalog(JdbcClient db, BusinessClock clock) {
    this.db = db;
    this.clock = clock;
  }

  public record WarehouseRow(
      long id,
      String code,
      String nameEn,
      String nameAr,
      String emirate,
      int onHand,
      int reserved) {}

  public List<WarehouseRow> warehouses() {
    return db.sql(
            """
            select w.id, w.code, w.name_en, w.name_ar, w.emirate,
                   coalesce(sum(s.on_hand), 0)::int as on_hand, coalesce(sum(s.reserved), 0)::int as reserved
            from warehouse w left join stock_level s on s.warehouse_id = w.id group by w.id order by w.id
            """)
        .query(WarehouseRow.class)
        .list();
  }

  /**
   * @param levels one per warehouse, in the order of the warehouses
   * @param onOrder approved with a supplier, but not here yet
   * @param wanted on orders of customers that wait because it is missing
   */
  public record ProductRow(
      long id,
      String sku,
      String nameEn,
      String nameAr,
      String category,
      String unit,
      long salePrice,
      long purchasePrice,
      @Nullable Long supplierId,
      @Nullable String supplierEn,
      @Nullable String supplierAr,
      int reorderPoint,
      int reorderQty,
      int onHand,
      int reserved,
      int onOrder,
      int wanted,
      long value,
      List<Level> levels) {}

  public record Level(long warehouseId, int onHand, int reserved) {}

  private record Flat(
      long id,
      String sku,
      String nameEn,
      String nameAr,
      String category,
      String unit,
      long salePrice,
      long purchasePrice,
      Long supplierId,
      String supplierEn,
      String supplierAr,
      int reorderPoint,
      int reorderQty,
      int onHand,
      int reserved,
      int onOrder,
      int wanted,
      long value) {}

  public List<ProductRow> products() {
    record Cell(long productId, long warehouseId, int onHand, int reserved) {}
    var levels =
        db
            .sql(
                """
                select p.id as product_id, w.id as warehouse_id, coalesce(s.on_hand, 0) as on_hand, coalesce(s.reserved, 0) as reserved
                from product p cross join warehouse w
                  left join stock_level s on s.product_id = p.id and s.warehouse_id = w.id order by p.id, w.id
                """)
            .query(Cell.class)
            .list()
            .stream()
            .collect(java.util.stream.Collectors.groupingBy(Cell::productId));
    return db
        .sql(
            """
            select p.id, p.sku, p.name_en, p.name_ar, p.category, p.unit, p.sale_price, p.purchase_price,
                   p.supplier_id, s.name_en as supplier_en, s.name_ar as supplier_ar, p.reorder_point, p.reorder_qty,
                   coalesce(v.on_hand, 0) as on_hand,
                   (select coalesce(sum(l.reserved), 0) from stock_level l where l.product_id = p.id)::int as reserved,
                   (select coalesce(sum(l.qty - l.received), 0) from purchase_order_line l join purchase_order o on o.id = l.order_id
                    where l.product_id = p.id and o.status in ('APPROVED', 'PARTLY_RECEIVED'))::int as on_order,
                   (select coalesce(sum(l.qty), 0) from sales_order_line l join sales_order o on o.id = l.order_id
                    where l.product_id = p.id and o.status in ('DRAFT', 'WAITING'))::int as wanted,
                   coalesce(v.value, 0) as value
            from product p left join stock_value v on v.product_id = p.id left join party s on s.id = p.supplier_id
            where p.active order by p.category, p.sku
            """)
        .query(Flat.class)
        .list()
        .stream()
        .map(f ->
            new ProductRow(
                f.id(),
                f.sku(),
                f.nameEn(),
                f.nameAr(),
                f.category(),
                f.unit(),
                f.salePrice(),
                f.purchasePrice(),
                f.supplierId(),
                f.supplierEn(),
                f.supplierAr(),
                f.reorderPoint(),
                f.reorderQty(),
                f.onHand(),
                f.reserved(),
                f.onOrder(),
                f.wanted(),
                f.value(),
                levels.getOrDefault(f.id(), List.of()).stream()
                    .map(c -> new Level(c.warehouseId(), c.onHand(), c.reserved()))
                    .toList()))
        .toList();
  }

  public record Move(
      LocalDate date,
      String kind,
      String source,
      String warehouseEn,
      String warehouseAr,
      int qty,
      long value,
      int balance,
      long balanceValue) {}

  public record ProductPage(ProductRow product, List<Move> moves) {}

  /** The latest 200 movements of a product with the stock after each of them. */
  public ProductPage product(long id) {
    var product =
        products().stream()
            .filter(p -> p.id() == id)
            .findFirst()
            .orElseThrow(() -> BusinessRule.notFound("product"));
    var moves =
        db.sql(
                """
                select m.moved_on as date, m.kind, m.source, w.name_en as warehouse_en, w.name_ar as warehouse_ar, m.qty, m.value,
                       (sum(m.qty) over (order by m.id))::int as balance, (sum(m.value) over (order by m.id))::bigint as balance_value
                from stock_move m join warehouse w on w.id = m.warehouse_id
                where m.product_id = :id order by m.id desc limit 200
                """)
            .param("id", id)
            .query(Move.class)
            .list();
    return new ProductPage(product, moves);
  }

  /**
   * What to order now: products whose free pieces and pieces on order together are below the
   * reorder point, or that customers wait for. Packs of the usual size, enough to get above it.
   */
  public record Suggestion(ProductRow product, int free, int suggested, long amount) {}

  public List<Suggestion> lowStock() {
    return products().stream()
        .map(p -> {
          int free = p.onHand() - p.reserved();
          int short_ = p.reorderPoint() - (free + p.onOrder() - p.wanted());
          if (short_ <= 0) return null;
          int packs = (short_ + p.reorderQty() - 1) / p.reorderQty();
          int qty = packs * p.reorderQty();
          return new Suggestion(p, free, qty, p.purchasePrice() * qty);
        })
        .filter(java.util.Objects::nonNull)
        .toList();
  }

  /**
   * @param open what is owed now
   * @param late the part of it that is past its due date
   * @param underWay orders that are confirmed, but not invoiced yet
   */
  public record PartyRow(
      long id,
      String code,
      String nameEn,
      String nameAr,
      @Nullable String trn,
      @Nullable String emirate,
      @Nullable String country,
      boolean export,
      @Nullable String phone,
      @Nullable String email,
      @Nullable String address,
      int termsDays,
      long creditLimit,
      long turnover,
      long open,
      long late,
      long underWay,
      @Nullable LocalDate lastOn) {}

  public List<PartyRow> customers() {
    return db.sql(
            """
            select p.id, p.code, p.name_en, p.name_ar, p.trn, p.emirate, p.country, p.export, p.phone, p.email, p.address, p.terms_days, p.credit_limit,
                   coalesce(i.turnover, 0)::bigint as turnover, coalesce(i.open, 0)::bigint as open, coalesce(i.late, 0)::bigint as late,
                   coalesce((select sum(o.total - coalesce((select sum(x.total) from invoice x where x.order_id = o.id), 0))
                             from sales_order o where o.customer_id = p.id
                               and o.status in ('CONFIRMED', 'PARTLY_DELIVERED', 'DELIVERED')), 0)::bigint as under_way,
                   i.last_on
            from party p left join (
              select customer_id, sum(net) as turnover, sum(open) as open,
                     sum(open) filter (where due_date < :today) as late, max(doc_date) as last_on
              from invoice group by customer_id) i on i.customer_id = p.id
            where p.kind = 'CUSTOMER' and p.active order by p.name_en
            """)
        .param("today", clock.today())
        .query(PartyRow.class)
        .list();
  }

  public List<PartyRow> suppliers() {
    return db.sql(
            """
            select p.id, p.code, p.name_en, p.name_ar, p.trn, p.emirate, p.country, p.export, p.phone, p.email, p.address, p.terms_days, p.credit_limit,
                   coalesce(b.turnover, 0)::bigint as turnover, coalesce(b.open, 0)::bigint as open, coalesce(b.late, 0)::bigint as late,
                   coalesce((select sum(o.total) from purchase_order o where o.supplier_id = p.id
                               and o.status in ('APPROVED', 'PARTLY_RECEIVED')), 0)::bigint as under_way,
                   b.last_on
            from party p left join (
              select supplier_id, sum(net) filter (where status = 'POSTED') as turnover, sum(open) as open,
                     sum(open) filter (where due_date < :today) as late, max(doc_date) as last_on
              from bill group by supplier_id) b on b.supplier_id = p.id
            where p.kind = 'SUPPLIER' and p.active order by p.name_en
            """)
        .param("today", clock.today())
        .query(PartyRow.class)
        .list();
  }

  public record EmployeeRow(
      long id,
      String code,
      String nameEn,
      String nameAr,
      String positionEn,
      String positionAr,
      LocalDate joinedOn,
      @Nullable LocalDate leftOn,
      long basic,
      long housing,
      long transport,
      String personId,
      String routingCode,
      String iban,
      long gratuity) {}

  public List<EmployeeRow> employees() {
    return db.sql(
            """
            select e.id, e.code, e.name_en, e.name_ar, e.position_en, e.position_ar, e.joined_on, e.left_on, e.basic, e.housing, e.transport,
                   e.person_id, e.routing_code, e.iban,
                   (e.opening_gratuity + coalesce((select sum(l.gratuity) from payroll_line l where l.employee_id = e.id), 0))::bigint as gratuity
            from employee e order by e.code
            """)
        .query(EmployeeRow.class)
        .list();
  }

  public record CompanyView(
      String nameEn,
      String nameAr,
      String trn,
      String addressEn,
      String addressAr,
      String phone,
      String iban,
      LocalDate booksStart,
      LocalDate today) {}

  public CompanyView company() {
    return db.sql(
            """
            select name_en, name_ar, trn, address_en, address_ar, phone, iban, books_start, cast(:today as date) as today from company
            """)
        .param("today", clock.today())
        .query(CompanyView.class)
        .single();
  }
}
