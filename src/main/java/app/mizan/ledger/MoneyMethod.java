package app.mizan.ledger;

/** Where money comes in or goes out. */
public enum MoneyMethod {
  BANK(AccountRole.BANK),
  CASH(AccountRole.CASH);

  private final AccountRole account;

  MoneyMethod(AccountRole account) {
    this.account = account;
  }

  public AccountRole account() {
    return account;
  }
}
