package app.mizan.ledger;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ledger")
@Tag(name = "Ledger")
class LedgerController {
  private final Ledger ledger;
  private final Periods periods;
  private final Accounts accounts;
  private final Commands commands;

  LedgerController(Ledger ledger, Periods periods, Accounts accounts, Commands commands) {
    this.ledger = ledger;
    this.periods = periods;
    this.accounts = accounts;
    this.commands = commands;
  }

  @PostMapping("/journals")
  @PreAuthorize("hasAuthority('LEDGER_WRITE')")
  Commands.Done write(
      @Valid @RequestBody Ledger.WriteJournal command,
      @RequestParam(defaultValue = "false") boolean preview) {
    return commands.run(preview, () -> ledger.write(command));
  }

  @PostMapping("/journals/{number}/reverse")
  @PreAuthorize("hasAuthority('LEDGER_WRITE')")
  Commands.Done reverse(@PathVariable String number, @Valid @RequestBody Ledger.Reverse command) {
    return commands.run(false, () -> ledger.reverse(number, command));
  }

  @PostMapping("/accounts")
  @PreAuthorize("hasAuthority('LEDGER_WRITE')")
  @ResponseStatus(HttpStatus.CREATED)
  void open(@Valid @RequestBody Accounts.OpenAccount command) {
    accounts.open(command);
  }

  @GetMapping("/periods")
  @PreAuthorize("hasAuthority('LEDGER_READ')")
  List<Periods.Period> periods() {
    return periods.all();
  }

  @PostMapping("/periods/{month}/close")
  @PreAuthorize("hasAuthority('LEDGER_WRITE')")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void close(@PathVariable LocalDate month) {
    periods.close(month);
  }
}
