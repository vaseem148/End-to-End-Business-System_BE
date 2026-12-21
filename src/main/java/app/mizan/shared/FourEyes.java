package app.mizan.shared;

/** Whoever creates an order cannot approve it, and nobody approves more than the role allows. */
public final class FourEyes {
  private FourEyes() {}

  public static void require(long createdBy, long total) {
    Actor actor = Actor.current();
    if (actor.id() == createdBy) {
      throw BusinessRule.forbidden(
          "four_eyes", "You created this order. Somebody else has to approve it.");
    }
    if (total > actor.role().approvalLimit()) {
      throw BusinessRule.forbidden(
              "above_limit", "This is above the limit that your role may approve.")
          .with("limit", actor.role().approvalLimit());
    }
  }
}
