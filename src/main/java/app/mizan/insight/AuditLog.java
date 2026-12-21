package app.mizan.insight;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class AuditLog {
  static final int PAGE = 60;

  public record FieldChange(String field, @Nullable String before, @Nullable String after) {}

  public record Entry(
      long id,
      Instant at,
      @Nullable String actorEn,
      @Nullable String actorAr,
      @Nullable String role,
      String entity,
      String ref,
      String action,
      List<FieldChange> changes) {}

  public record AuditPage(List<Entry> entries, long found, int page, int pages) {}

  private final JdbcClient db;
  private final JsonMapper json;

  AuditLog(JdbcClient db, JsonMapper json) {
    this.db = db;
    this.json = json;
  }

  @Transactional(readOnly = true)
  public AuditPage list(String ref, String entity, Long actor, int page) {
    String where =
        """
        where (cast(:ref as text) is null or a.ref ilike :ref)
          and (cast(:entity as text) is null or a.entity = :entity)
          and (cast(:actor as bigint) is null or a.actor_id = :actor)
        """;
    String like = Documents.like(ref);
    long found =
        db.sql("select count(*) from audit_log a " + where)
            .param("ref", like)
            .param("entity", entity)
            .param("actor", actor)
            .query(Long.class)
            .single();
    int pages = (int) Math.max(1, (found + PAGE - 1) / PAGE);
    int current = Math.clamp(page, 1, pages);
    var entries =
        db.sql(
                "select a.id, a.at, u.name_en, u.name_ar, u.role, a.entity, a.ref, a.action, a.changes::text as changes"
                    + " from audit_log a left join app_user u on u.id = a.actor_id "
                    + where
                    + " order by a.at desc, a.id desc limit :limit offset :offset")
            .param("ref", like)
            .param("entity", entity)
            .param("actor", actor)
            .param("limit", PAGE)
            .param("offset", (current - 1) * PAGE)
            .query((rs, i) ->
                new Entry(
                    rs.getLong("id"),
                    rs.getTimestamp("at").toInstant(),
                    rs.getString("name_en"),
                    rs.getString("name_ar"),
                    rs.getString("role"),
                    rs.getString("entity"),
                    rs.getString("ref"),
                    rs.getString("action"),
                    changes(rs.getString("changes"))))
            .list();
    return new AuditPage(entries, found, current, pages);
  }

  private List<FieldChange> changes(String text) {
    return json.readTree(text).properties().stream()
        .map(e -> new FieldChange(e.getKey(), text(e.getValue().get(0)), text(e.getValue().get(1))))
        .toList();
  }

  private static String text(JsonNode node) {
    return node == null || node.isNull() ? null : node.asString();
  }
}
