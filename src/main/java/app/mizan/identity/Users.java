package app.mizan.identity;

import app.mizan.shared.Actor;
import app.mizan.shared.Role;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Users {
  private final UserRepository users;
  private final PasswordEncoder passwords;

  Users(UserRepository users, PasswordEncoder passwords) {
    this.users = users;
    this.passwords = passwords;
  }

  @Transactional
  public Actor create(String email, String nameEn, String nameAr, Role role, String password) {
    var user =
        users.save(
            new AppUser(email.toLowerCase(), nameEn, nameAr, role, passwords.encode(password)));
    return new Actor(user.id, role);
  }
}
