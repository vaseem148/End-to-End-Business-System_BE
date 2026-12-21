package app.mizan.people;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.LocalDate;

@Entity
class Employee {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  Long id;

  String code;
  String nameEn;
  String nameAr;
  String positionEn;
  String positionAr;
  LocalDate joinedOn;
  LocalDate leftOn;
  long basic;
  long housing;
  long transport;
  String personId;
  String routingCode;
  String iban;
  long openingGratuity;

  protected Employee() {}

  Employee(String code) {
    this.code = code;
  }

  final void apply(Employees.SaveEmployee command) {
    nameEn = command.nameEn().strip();
    nameAr = command.nameAr().strip();
    positionEn = command.positionEn().strip();
    positionAr = command.positionAr().strip();
    joinedOn = command.joinedOn();
    leftOn = command.leftOn();
    basic = command.basic();
    housing = command.housing();
    transport = command.transport();
    personId = command.personId();
    routingCode = command.routingCode();
    iban = command.iban();
  }

  boolean worksIn(LocalDate month) {
    return joinedOn.isBefore(month.plusMonths(1)) && (leftOn == null || !leftOn.isBefore(month));
  }
}
