package app.mizan.purchasing;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface BillRepository extends JpaRepository<Bill, Long> {
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Bill> findByNumber(String number);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  List<Bill> findByNumberInOrderById(Collection<String> numbers);
}
