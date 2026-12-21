package app.mizan.sales;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface DeliveryRepository extends JpaRepository<Delivery, Long> {
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Delivery> findByNumber(String number);
}
