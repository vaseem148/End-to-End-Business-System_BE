package app.mizan.identity;

import app.mizan.shared.BusinessRule;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Slows down guessing: ten wrong passwords for one account from one address, or sixty attempts of
 * any kind from one address, within five minutes. It lives in memory, one server is enough here.
 */
@Component
class SignInLimiter {
  private static final Duration WINDOW = Duration.ofMinutes(5);
  private static final int WRONG = 10;
  private static final int ATTEMPTS = 60;
  private static final int MAX_KEYS = 20_000;

  private final Map<String, Deque<Instant>> events = new ConcurrentHashMap<>();

  void check(String address, String email) {
    if (count(address) >= ATTEMPTS || count(address + "|" + email) >= WRONG) {
      throw BusinessRule.tooMany(
          "too_many_attempts", "Too many attempts. Try again in five minutes.");
    }
    add(address);
  }

  void wrong(String address, String email) {
    add(address + "|" + email);
  }

  private int count(String key) {
    var times = events.get(key);
    if (times == null) return 0;
    synchronized (times) {
      Instant start = Instant.now().minus(WINDOW);
      while (!times.isEmpty() && times.peekFirst().isBefore(start)) times.pollFirst();
      if (times.isEmpty()) events.remove(key, times);
      return times.size();
    }
  }

  private void add(String key) {
    if (events.size() > MAX_KEYS) events.clear();
    var times = events.computeIfAbsent(key, k -> new ArrayDeque<>());
    synchronized (times) {
      times.addLast(Instant.now());
    }
  }
}
