package app.mizan.shared;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Component;

/**
 * The only source of time. The demo company is built by running the real services at moments in the
 * past; a scoped value moves the clock for that code and for nothing else.
 */
@Component
public class BusinessClock {
  public static final ZoneId UAE = ZoneId.of("Asia/Dubai");
  private static final ScopedValue<Instant> MOVED = ScopedValue.newInstance();

  public Instant now() {
    return (MOVED.isBound() ? MOVED.get() : Instant.now()).truncatedTo(ChronoUnit.MICROS);
  }

  public LocalDate today() {
    return LocalDate.ofInstant(now(), UAE);
  }

  public <T> T at(Instant moment, ScopedValue.CallableOp<T, RuntimeException> work) {
    return ScopedValue.where(MOVED, moment).call(work);
  }
}
