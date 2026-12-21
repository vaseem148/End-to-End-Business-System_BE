package app.mizan.parties;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

@Entity
class Party {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  Long id;

  @Enumerated(EnumType.STRING)
  Parties.Kind kind;

  String code;
  String nameEn;
  String nameAr;
  String trn;
  String emirate;
  String country;
  boolean export;
  String phone;
  String email;
  String address;
  int termsDays;
  long creditLimit;
  boolean active = true;

  protected Party() {}

  Party(Parties.Kind kind, String code) {
    this.kind = kind;
    this.code = code;
  }

  void apply(Parties.SaveParty command) {
    nameEn = command.nameEn().strip();
    nameAr = command.nameAr().strip();
    trn = command.trn();
    emirate = command.export() ? null : command.emirate();
    country = command.export() ? command.country() : "AE";
    export = command.export();
    phone = command.phone();
    email = command.email();
    address = command.address();
    termsDays = command.termsDays();
    creditLimit = command.creditLimit();
  }

  Parties.PartyInfo info() {
    return new Parties.PartyInfo(id, nameEn, export, termsDays, creditLimit);
  }
}
