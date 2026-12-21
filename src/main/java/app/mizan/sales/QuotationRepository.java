package app.mizan.sales;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

/** The finders of all documents lock the row: whoever loads one is about to change it. */
interface QuotationRepository extends JpaRepository<Quotation, Long> {
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Quotation> findByNumber(String number);
}
