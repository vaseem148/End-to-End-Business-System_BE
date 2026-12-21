package app.mizan.shared;

/** Who is doing this. */
public record Actor(long id, Role role) {
  private static final ScopedValue<Actor> CURRENT = ScopedValue.newInstance();

  public static Actor current() {
    if (!CURRENT.isBound()) throw new IllegalStateException("Nobody is acting");
    return CURRENT.get();
  }

  static Actor currentOrNull() {
    return CURRENT.isBound() ? CURRENT.get() : null;
  }

  public <T, X extends Throwable> T call(ScopedValue.CallableOp<T, X> work) throws X {
    return ScopedValue.where(CURRENT, this).call(work);
  }

  public void require(Permission permission) {
    if (!role.can(permission))
      throw BusinessRule.forbidden("not_allowed", "Your role cannot do this.");
  }
}
