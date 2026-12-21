package app.mizan.ledger;

import app.mizan.shared.DryRun;
import java.util.List;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Carries out a command that ends in a document, or only shows what it would post. */
@Component
public class Commands {
  private final DryRun dryRun;
  private final Ledger ledger;

  Commands(DryRun dryRun, Ledger ledger) {
    this.dryRun = dryRun;
    this.ledger = ledger;
  }

  /**
   * @param number the document that was made; null in a preview
   * @param entries what went, or would go, to the ledger
   */
  public record Done(@Nullable String number, List<EntryView> entries) {}

  public Done run(boolean preview, Supplier<String> command) {
    if (preview) return dryRun.of(() -> new Done(null, ledger.entriesOf(command.get())));
    String number = command.get();
    return new Done(number, ledger.entriesOf(number));
  }
}
