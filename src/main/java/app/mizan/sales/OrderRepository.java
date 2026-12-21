package app.mizan.sales;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface OrderRepository extends JpaRepository<SalesOrder, Long> {
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<SalesOrder> findByNumber(String number);
}
