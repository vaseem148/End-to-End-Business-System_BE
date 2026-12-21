package app.mizan.people;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface PayrollRunRepository extends JpaRepository<PayrollRun, Long> {
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<PayrollRun> findByNumber(String number);

  @Query("select r from PayrollRun r where r.number = :number")
  Optional<PayrollRun> readByNumber(String number);

  boolean existsByMonth(LocalDate month);

  @Query("select coalesce(sum(l.gratuity), 0) from PayrollRunLine l where l.employeeId = :employee")
  long gratuityOf(long employee);
}
