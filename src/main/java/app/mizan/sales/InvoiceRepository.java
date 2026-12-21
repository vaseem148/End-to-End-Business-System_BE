package app.mizan.sales;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface InvoiceRepository extends JpaRepository<Invoice, Long> {
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Invoice> findByNumber(String number);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  List<Invoice> findByNumberInOrderById(Collection<String> numbers);
}
