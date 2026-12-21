package app.mizan.ledger;

import java.time.LocalDate;
import java.util.List;

/** Other modules say here what is still unfinished in a month. */
public interface ClosingCheck {
  /**
   * @param code what is missing, for the web app to translate
   * @param documents the numbers of the documents concerned, if any
   * @param blocking whether the month cannot be closed before this is solved
   */
  record Issue(String code, List<String> documents, boolean blocking) {}

  List<Issue> openIn(LocalDate month);
}
