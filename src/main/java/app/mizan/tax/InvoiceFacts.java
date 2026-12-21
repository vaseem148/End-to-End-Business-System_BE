package app.mizan.tax;

import app.mizan.shared.Money;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Everything that an electronic invoice or credit note says, before it is written as XML. */
public record InvoiceFacts(
    boolean creditNote,
    String number,
    LocalDate date,
    @Nullable LocalDate dueDate,
    String order,
    String delivery,
    LocalDate deliveredOn,
    @Nullable CreditOf creditOf,
    Seller seller,
    Buyer buyer,
    List<Line> lines,
    long net,
    long vat,
    long total) {

  /** The invoice that a credit note takes back, and why. */
  public record CreditOf(String invoice, LocalDate date, String reason) {}

  public record Seller(
      String name,
      String trn,
      String tradeLicence,
      String address,
      String emirate,
      String phone,
      String iban) {}

  public record Buyer(
      long id,
      String name,
      @Nullable String trn,
      @Nullable String address,
      @Nullable String emirate,
      @Nullable String country,
      boolean export,
      @Nullable String phone,
      @Nullable String email) {}

  public record Line(
      String sku,
      String name,
      String unit,
      int qty,
      long unitPrice,
      int vatBp,
      long net,
      long vat) {}

  /** One rule that the receiver of an electronic invoice will check, and whether it holds. */
  public record Finding(String code, boolean ok) {}

  /** The rules that can be checked here. An accredited provider checks many more. */
  public List<Finding> findings() {
    var findings = new ArrayList<Finding>();
    boolean knowsUs =
        isTrn(seller.trn()) && filled(seller.tradeLicence()) && filled(seller.address());
    findings.add(new Finding("seller", knowsUs));
    // Without a tax number there is no address in the network, and nobody to send it to.
    findings.add(new Finding("buyer_trn", buyer.export() || isTrn(buyer.trn())));
    boolean knowsWhere = filled(buyer.address()) && (filled(buyer.emirate()) || buyer.export());
    findings.add(new Finding("buyer_address", knowsWhere));
    findings.add(new Finding("buyer_country", filled(buyer.country())));
    boolean linesAddUp = !lines.isEmpty() && lines.stream().allMatch(InvoiceFacts::addsUp);
    findings.add(new Finding("lines", linesAddUp));
    findings.add(new Finding("totals", totalsAddUp()));
    if (creditNote) {
      findings.add(new Finding("credit_reference", creditOf != null && filled(creditOf.reason())));
    }
    return findings;
  }

  private static boolean addsUp(Line l) {
    return l.net() == Money.times(l.unitPrice(), l.qty());
  }

  /**
   * VAT is rounded on every line, as the tax authority asks. The network compares it with the rate
   * on the whole amount and allows a difference of less than one dirham.
   */
  private boolean totalsAddUp() {
    Map<Integer, Long> netByRate =
        lines.stream()
            .collect(Collectors.groupingBy(Line::vatBp, Collectors.summingLong(Line::net)));
    long onTheWhole =
        netByRate.entrySet().stream().mapToLong(r -> Money.vat(r.getValue(), r.getKey())).sum();
    return net == lines.stream().mapToLong(Line::net).sum()
        && vat == lines.stream().mapToLong(Line::vat).sum()
        && total == net + vat
        && Math.abs(vat - onTheWhole) < 1_00;
  }

  static boolean isTrn(@Nullable String trn) {
    return trn != null && trn.matches("\\d{15}");
  }

  static boolean filled(@Nullable String text) {
    return text != null && !text.isBlank();
  }
}
