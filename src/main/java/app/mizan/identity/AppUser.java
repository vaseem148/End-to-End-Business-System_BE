package app.mizan.identity;

import app.mizan.shared.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

@Entity
class AppUser {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  Long id;

  String email;
  String nameEn;
  String nameAr;

  @Enumerated(EnumType.STRING)
  Role role;

  @Column(name = "password_hash")
  String passwordHash;

  boolean active = true;

  protected AppUser() {}

  AppUser(String email, String nameEn, String nameAr, Role role, String passwordHash) {
    this.email = email;
    this.nameEn = nameEn;
    this.nameAr = nameAr;
    this.role = role;
    this.passwordHash = passwordHash;
  }
}
