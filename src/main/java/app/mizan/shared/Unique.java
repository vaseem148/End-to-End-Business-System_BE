package app.mizan.shared;

import java.util.HashSet;
import java.util.List;
import java.util.function.Function;

public final class Unique {
  private Unique() {}

  /** A document names each product, invoice or line once. That keeps every rule about it simple. */
  public static <T> void require(List<T> lines, Function<T, ?> key) {
    var seen = new HashSet<Object>();
    for (T line : lines) {
      if (!seen.add(key.apply(line))) {
        throw BusinessRule.invalid(
            "twice", "The same thing is on this document twice. Put it on one line.");
      }
    }
  }
}
