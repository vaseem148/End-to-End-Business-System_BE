package app.mizan.parties;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface PartyRepository extends JpaRepository<Party, Long> {
  Optional<Party> findByIdAndKind(long id, Parties.Kind kind);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Party> findLockedByIdAndKind(long id, Parties.Kind kind);

  long countByKind(Parties.Kind kind);
}
