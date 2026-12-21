package app.mizan;

import static app.mizan.purchasing.ThreeWayMatch.Reason.PRICE;
import static app.mizan.purchasing.ThreeWayMatch.Reason.QUANTITY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.mizan.people.Gratuity;
import app.mizan.purchasing.ThreeWayMatch;
import app.mizan.shared.Money;
import app.mizan.stock.MovingAverage;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The arithmetic, without a server and without a database. */
class RulesTest {
  @ParameterizedTest(name = "5 % of {0} fils is {1}")
  @CsvSource({"10000, 500", "9, 0", "10, 1", "29, 1", "30, 2", "-10, -1", "0, 0"})
  void vatIsRoundedHalfUp(long net, long vat) {
    assertThat(Money.vat(net, 500)).isEqualTo(vat);
  }

  @Test
  void anAmountThatDoesNotFitIsAnErrorAndNotAWrongNumber() {
    assertThatThrownBy(() -> Money.times(Long.MAX_VALUE / 2, 3))
        .isInstanceOf(ArithmeticException.class);
  }

  @Test
  void anIssueTakesTheAverageAndTheLastPieceTakesTheRest() {
    // 3 pieces worth 1.00 dirham: 33, then 34, then the 33 fils that are left.
    assertThat(MovingAverage.costOf(1, 3, 100)).isEqualTo(33);
    assertThat(MovingAverage.costOf(1, 2, 67)).isEqualTo(34);
    assertThat(MovingAverage.costOf(1, 1, 33)).isEqualTo(33);
    assertThatThrownBy(() -> MovingAverage.costOf(4, 3, 100))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aBillThatFitsOrIsCheaperPasses() {
    assertThat(match(10, 20_00, 10, 0, 20_00)).isEmpty();
    assertThat(match(10, 18_00, 10, 0, 20_00)).isEmpty();
  }

  @Test
  void morePiecesThanArrivedAreHeld() {
    var difference = match(10, 20_00, 8, 0, 20_00).getFirst();
    assertThat(difference.reason()).isEqualTo(QUANTITY);
    assertThat(difference.expectedQty()).isEqualTo(8);
    assertThat(difference.amount()).isEqualTo(40_00);
    // Six of the ten that arrived are on an earlier bill.
    assertThat(match(5, 20_00, 10, 6, 20_00).getFirst().expectedQty()).isEqualTo(4);
  }

  @Test
  void aPriceMayBeOffByOnePercentAndFiftyDirhamsAtMost() {
    assertThat(match(10, 20_20, 10, 0, 20_00)).isEmpty();
    assertThat(match(10, 20_21, 10, 0, 20_00).getFirst().reason()).isEqualTo(PRICE);
    // One percent of a large line would be 100 dirhams, so the 50 are the limit there.
    assertThat(match(100, 100_50, 100, 0, 100_00)).isEmpty();
    assertThat(match(100, 100_51, 100, 0, 100_00).getFirst().amount()).isEqualTo(51_00);
  }

  private static List<ThreeWayMatch.Difference> match(
      int billed, long price, int received, int before, long ordered) {
    return ThreeWayMatch.compare(
        List.of(new ThreeWayMatch.Input(1, billed, price, received, before, ordered)));
  }

  @Test
  void gratuityFollowsTheLawOnServiceYears() {
    LocalDate joined = LocalDate.of(2015, 1, 1);
    // One year: 21 of 30 days of basic pay. Five years: 105. The sixth adds 30.
    assertThat(Gratuity.earned(3_000_00, joined, joined.plusDays(364))).isEqualTo(2_100_00);
    assertThat(Gratuity.earned(3_000_00, joined, joined.plusDays(5 * 365 - 1)))
        .isEqualTo(10_500_00);
    assertThat(Gratuity.earned(3_000_00, joined, joined.plusDays(6 * 365 - 1)))
        .isEqualTo(13_500_00);
    assertThat(Gratuity.earned(3_000_00, joined, joined.minusDays(3))).isZero();
    assertThat(Gratuity.earned(3_000_00, joined, joined.plusYears(60))).isEqualTo(24 * 3_000_00);
  }

  @Test
  void theAddressOfTheDatabaseIsTranslatedForJava() {
    var neon =
        DatabaseUrl.toProperties(
            "postgresql://mizan:p%40ss+1@db.example/books?sslmode=require&channel_binding=require");
    assertThat(neon)
        .containsEntry(
            "spring.datasource.url",
            "jdbc:postgresql://db.example/books?sslmode=require&channelBinding=require")
        .containsEntry("spring.datasource.username", "mizan")
        .containsEntry("spring.datasource.password", "p@ss+1");
    assertThat(DatabaseUrl.toProperties("jdbc:postgresql://db.example/books"))
        .containsEntry("spring.datasource.url", "jdbc:postgresql://db.example/books");
    assertThat(DatabaseUrl.toProperties(null)).isEmpty();
  }
}
