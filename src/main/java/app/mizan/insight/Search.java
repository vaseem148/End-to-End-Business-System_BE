package app.mizan.insight;

import app.mizan.shared.Actor;
import app.mizan.shared.Permission;
import app.mizan.shared.Role;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What the command palette finds: documents, customers, suppliers and products. */
@Service
public class Search {
  /**
   * @param type DOCUMENT, CUSTOMER, SUPPLIER or PRODUCT
   * @param key the number of a document, the id of everything else
   */
  public record Hit(
      String type,
      String key,
      String code,
      @Nullable String titleEn,
      @Nullable String titleAr,
      @Nullable String status,
      @Nullable Long amount) {}

  private final JdbcClient db;

  Search(JdbcClient db) {
    this.db = db;
  }

  @Transactional(readOnly = true)
  public List<Hit> find(String q) {
    String like = Documents.like(q);
    if (like == null) return List.of();
    Role role = Actor.current().role();
    List<Hit> hits = new ArrayList<>();
    hits.addAll(
        db.sql(
                """
                select 'DOCUMENT' as type, d.number as key, d.number as code, p.name_en as title_en, p.name_ar as title_ar, d.status, d.total as amount
                from document d left join party p on p.id = d.party_id
                where d.kind in (:kinds) and (d.number ilike :q or d.reference ilike :q)
                order by d.doc_date desc, d.number desc limit 8
                """)
            .param("kinds", DocumentKind.readableBy(role))
            .param("q", like)
            .query(Hit.class)
            .list());
    List<String> parties = new ArrayList<>();
    if (role.can(Permission.SALES_READ)) parties.add("CUSTOMER");
    if (role.can(Permission.PURCHASE_READ)) parties.add("SUPPLIER");
    hits.addAll(
        db.sql(
                """
                select kind as type, id::text as key, code, name_en as title_en, name_ar as title_ar, null as status, null::bigint as amount
                from party where kind in (:kinds) and (name_en ilike :q or name_ar ilike :q or code ilike :q or trn ilike :q)
                order by name_en limit 6
                """)
            .param("kinds", parties)
            .param("q", like)
            .query(Hit.class)
            .list());
    hits.addAll(
        db.sql(
                """
                select 'PRODUCT' as type, id::text as key, sku as code, name_en as title_en, name_ar as title_ar, null as status, null::bigint as amount
                from product where name_en ilike :q or name_ar ilike :q or sku ilike :q order by sku limit 6
                """)
            .param("q", like)
            .query(Hit.class)
            .list());
    return hits;
  }
}
