package app.mizan.ledger;

import app.mizan.shared.BusinessRule;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Accounts of the company's own, next to the ones that the documents post to. Entries by hand can
 * use them at once, and every report shows them.
 */
@Service
public class Accounts {
  /** The first digit of the code says what kind of account it is. The database insists on it. */
  public record OpenAccount(
      @NotBlank @Pattern(regexp = "[1-6]\\d{3}") String code,
      @NotBlank @Size(max = 120) String nameEn,
      @NotBlank @Size(max = 120) String nameAr) {
    String type() {
      return switch (code.charAt(0)) {
        case '1' -> "ASSET";
        case '2' -> "LIABILITY";
        case '3' -> "EQUITY";
        case '4' -> "INCOME";
        default -> "EXPENSE";
      };
    }
  }

  private final JdbcClient db;

  Accounts(JdbcClient db) {
    this.db = db;
  }

  @Transactional
  public void open(OpenAccount command) {
    try {
      db.sql("insert into account (code, name_en, name_ar, type) values (:code, :en, :ar, :type)")
          .param("code", command.code())
          .param("en", command.nameEn().strip())
          .param("ar", command.nameAr().strip())
          .param("type", command.type())
          .update();
    } catch (DuplicateKeyException e) {
      throw BusinessRule.conflict("account_taken", "Another account has this number.");
    }
  }
}
