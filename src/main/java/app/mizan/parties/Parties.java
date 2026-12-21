package app.mizan.parties;

import app.mizan.shared.Actor;
import app.mizan.shared.BusinessRule;
import app.mizan.shared.Permission;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Parties {
  public enum Kind {
    CUSTOMER,
    SUPPLIER
  }

  public record PartyInfo(long id, String name, boolean export, int termsDays, long creditLimit) {}

  public record SaveParty(
      @NotBlank @Size(max = 160) String nameEn,
      @NotBlank @Size(max = 160) String nameAr,
      @Pattern(regexp = "\\d{15}") @Nullable String trn,
      @Pattern(regexp = "AUH|DXB|SHJ|AJM|UAQ|RAK|FUJ") @Nullable String emirate,
      @Pattern(regexp = "[A-Z]{2}") @Nullable String country,
      boolean export,
      @Size(max = 40) @Nullable String phone,
      @Email @Size(max = 160) @Nullable String email,
      @Size(max = 300) @Nullable String address,
      @PositiveOrZero @Max(180) int termsDays,
      @PositiveOrZero @Max(1_000_000_000_00L) long creditLimit) {}

  private final PartyRepository parties;

  Parties(PartyRepository parties) {
    this.parties = parties;
  }

  @Transactional
  public long create(Kind kind, SaveParty command) {
    long next = parties.countByKind(kind) + 1;
    Party party = new Party(kind, "%s-%03d".formatted(kind == Kind.CUSTOMER ? "C" : "S", next));
    party.apply(command);
    if (!mayGiveCredit()) party.creditLimit = 0;
    return parties.save(party).id;
  }

  @Transactional
  public void update(Kind kind, long id, SaveParty command) {
    Party party =
        parties.findByIdAndKind(id, kind).orElseThrow(() -> BusinessRule.notFound(name(kind)));
    long limit = party.creditLimit;
    party.apply(command);
    if (!mayGiveCredit()) party.creditLimit = limit;
  }

  @Transactional(readOnly = true)
  public PartyInfo require(Kind kind, long id) {
    return parties
        .findByIdAndKind(id, kind)
        .filter(p -> p.active)
        .orElseThrow(() -> BusinessRule.notFound(name(kind)))
        .info();
  }

  /** Two orders of one customer must not both use the same credit, so they take turns here. */
  @Transactional
  public PartyInfo lock(Kind kind, long id) {
    return parties
        .findLockedByIdAndKind(id, kind)
        .orElseThrow(() -> BusinessRule.notFound(name(kind)))
        .info();
  }

  /** Whoever sells does not decide how much credit the customer gets. */
  private static boolean mayGiveCredit() {
    return Actor.current().role().can(Permission.INVOICE_WRITE);
  }

  private static String name(Kind kind) {
    return kind.name().toLowerCase();
  }
}
