package app.mizan.insight;

import app.mizan.ledger.EntryView;
import app.mizan.purchasing.ThreeWayMatch;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** One document with everything that belongs to it. What a kind does not have is null or empty. */
public record DocumentView(
    DocumentKind kind,
    String number,
    LocalDate date,
    @Nullable LocalDate dueDate,
    String status,
    @Nullable PartyView party,
    @Nullable WarehouseView warehouse,
    @Nullable WarehouseView toWarehouse,
    @Nullable String parent,
    @Nullable String reference,
    @Nullable String method,
    @Nullable String note,
    @Nullable String reason,
    @Nullable Boolean restocked,
    @Nullable LocalDate month,
    PersonView createdBy,
    Instant createdAt,
    @Nullable PersonView approvedBy,
    @Nullable Instant approvedAt,
    @Nullable Long net,
    @Nullable Long vat,
    @Nullable Long total,
    @Nullable Long open,
    @Nullable Long paid,
    @Nullable Long credited,
    List<LineView> lines,
    List<SalaryView> salaries,
    List<ShareView> shares,
    List<ThreeWayMatch.Difference> differences,
    List<StepView> trail,
    List<EntryView> entries,
    List<ActionView> actions) {

  public record PartyView(
      long id,
      String kind,
      String code,
      String nameEn,
      String nameAr,
      @Nullable String trn,
      @Nullable String emirate,
      boolean export,
      @Nullable String address,
      @Nullable String phone,
      int termsDays,
      long creditLimit) {}

  public record WarehouseView(long id, String code, String nameEn, String nameAr, String emirate) {}

  public record PersonView(long id, String nameEn, String nameAr, String role) {}

  /**
   * @param done delivered, received or credited pieces
   * @param billed pieces that the supplier has billed
   * @param free pieces that could be promised now, for orders that are not confirmed
   * @param value cost, stock value or count difference
   */
  public record LineView(
      long productId,
      String sku,
      String nameEn,
      String nameAr,
      String unit,
      int qty,
      @Nullable Long unitPrice,
      @Nullable Integer vatBp,
      @Nullable Long net,
      @Nullable Long vat,
      @Nullable Integer done,
      @Nullable Integer reserved,
      @Nullable Integer billed,
      @Nullable Integer free,
      @Nullable Integer expected,
      @Nullable Long value) {}

  public record SalaryView(
      long employeeId,
      String code,
      String nameEn,
      String nameAr,
      long basic,
      long housing,
      long transport,
      long additions,
      int unpaidDays,
      long deductions,
      long net,
      long gratuity) {}

  /** Which invoice or bill a sum of money belongs to. */
  public record ShareView(String number, long amount, long total, long open) {}

  public record StepView(
      DocumentKind kind, String number, LocalDate date, String status, @Nullable Long total) {}

  /**
   * @param blocked why this person cannot do it, although the document would allow it
   */
  public record ActionView(Action action, @Nullable String blocked) {}

  public enum Action {
    ACCEPT,
    DECLINE,
    CONFIRM,
    APPROVE,
    REJECT,
    CANCEL,
    DELIVER,
    INVOICE,
    RECEIVE_MONEY,
    CREDIT,
    RECEIVE_GOODS,
    ENTER_BILL,
    ACCEPT_DIFFERENCE,
    MATCH_AGAIN,
    PAY,
    PAY_SALARIES,
    SALARY_FILE,
    REVERSE
  }
}
