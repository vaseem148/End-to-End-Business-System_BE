package app.mizan.people;

import app.mizan.shared.BusinessRule;
import app.mizan.shared.Money;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Employees {
  public record SaveEmployee(
      @NotBlank @Size(max = 120) String nameEn,
      @NotBlank @Size(max = 120) String nameAr,
      @NotBlank @Size(max = 120) String positionEn,
      @NotBlank @Size(max = 120) String positionAr,
      @NotNull LocalDate joinedOn,
      @Nullable LocalDate leftOn,
      @Positive @Max(Money.MAX_PRICE) long basic,
      @PositiveOrZero @Max(Money.MAX_PRICE) long housing,
      @PositiveOrZero @Max(Money.MAX_PRICE) long transport,
      @NotNull @Pattern(regexp = "\\d{14}") String personId,
      @NotNull @Pattern(regexp = "\\d{9}") String routingCode,
      @NotNull @Pattern(regexp = "AE\\d{21}") String iban) {}

  private final EmployeeRepository employees;

  Employees(EmployeeRepository employees) {
    this.employees = employees;
  }

  @Transactional
  public long hire(SaveEmployee command) {
    return hire(command, 0);
  }

  /** For people who were there before the books started, and had earned something already. */
  @Transactional
  public long hire(SaveEmployee command, long openingGratuity) {
    var employee = new Employee("E-%03d".formatted(employees.count() + 1));
    employee.apply(command);
    employee.openingGratuity = openingGratuity;
    return employees.save(employee).id;
  }

  @Transactional
  public void update(long id, SaveEmployee command) {
    employees.findById(id).orElseThrow(() -> BusinessRule.notFound("employee")).apply(command);
  }
}
