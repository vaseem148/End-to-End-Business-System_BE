package app.mizan.insight;

import app.mizan.shared.Actor;
import app.mizan.shared.BusinessRule;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lists of documents, all from one view. */
@Service
@Transactional(readOnly = true)
public class Documents {
  static final int PAGE = 50;

  public record Row(
      DocumentKind kind,
      String number,
      LocalDate date,
      @Nullable LocalDate dueDate,
      @Nullable Long partyId,
      @Nullable String partyEn,
      @Nullable String partyAr,
      @Nullable String warehouseEn,
      @Nullable String warehouseAr,
      @Nullable String intoEn,
      @Nullable String intoAr,
      String status,
      @Nullable Long total,
      @Nullable Long open,
      @Nullable String parent,
      @Nullable String reference,
      String createdByEn,
      String createdByAr) {}

  /**
   * @param counts how many documents there are in each status, before the status filter
   */
  public record Page(List<Row> rows, long found, int page, int pages, Map<String, Long> counts) {}

  static final String ROW =
      """
      select d.kind, d.number, d.doc_date as date, d.due_date, d.party_id, p.name_en as party_en, p.name_ar as party_ar,
             w.name_en as warehouse_en, w.name_ar as warehouse_ar, i.name_en as into_en, i.name_ar as into_ar, d.status, d.total, d.open, d.parent, d.reference,
             u.name_en as created_by_en, u.name_ar as created_by_ar
      from document d
        left join party p on p.id = d.party_id
        left join warehouse w on w.id = d.warehouse_id
        left join stock_transfer t on d.kind = 'TRANSFER' and t.number = d.number
        left join warehouse i on i.id = t.to_id
        join app_user u on u.id = d.created_by
      """;

  private static final String WHERE =
      """
      where d.kind in (:kinds)
        and (cast(:party as bigint) is null or d.party_id = :party)
        and (cast(:q as text) is null or d.number ilike :q or d.reference ilike :q
             or p.name_en ilike :q or p.name_ar ilike :q or d.parent ilike :q)
      """;

  private final JdbcClient db;

  Documents(JdbcClient db) {
    this.db = db;
  }

  public Page list(List<DocumentKind> wanted, String status, Long party, String q, int page) {
    var readable = DocumentKind.readableBy(Actor.current().role());
    var kinds =
        wanted == null || wanted.isEmpty()
            ? readable
            : wanted.stream().map(Enum::name).filter(readable::contains).toList();
    if (kinds.isEmpty()) throw BusinessRule.forbidden("not_allowed", "Your role cannot see this.");
    String like = like(q);
    Map<String, Long> counts = new LinkedHashMap<>();
    db.sql(
            """
            select d.status, count(*) from document d left join party p on p.id = d.party_id
            """
                + WHERE
                + " group by d.status order by d.status")
        .param("kinds", kinds)
        .param("party", party)
        .param("q", like)
        .query((rs, i) -> counts.put(rs.getString(1), rs.getLong(2)))
        .list();
    boolean all = status == null || status.isBlank();
    long found =
        all
            ? counts.values().stream().mapToLong(Long::longValue).sum()
            : counts.getOrDefault(status, 0L);
    int pages = (int) Math.max(1, (found + PAGE - 1) / PAGE);
    int current = Math.clamp(page, 1, pages);
    var rows =
        db.sql(
                ROW
                    + WHERE
                    + (all ? "" : " and d.status = :status")
                    + " order by d.doc_date desc, d.created_at desc, d.number desc limit :limit offset :offset")
            .param("kinds", kinds)
            .param("party", party)
            .param("q", like)
            .param("status", status)
            .param("limit", PAGE)
            .param("offset", (current - 1) * PAGE)
            .query(Row.class)
            .list();
    return new Page(rows, found, current, pages, counts);
  }

  static String like(String q) {
    if (q == null || q.isBlank()) return null;
    return "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
  }
}
