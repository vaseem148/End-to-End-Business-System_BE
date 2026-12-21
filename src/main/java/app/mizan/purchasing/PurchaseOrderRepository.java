package app.mizan.purchasing;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, Long> {
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<PurchaseOrder> findByNumber(String number);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<PurchaseOrder> findLockedById(long id);
}
