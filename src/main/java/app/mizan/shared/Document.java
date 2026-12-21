package app.mizan.shared;

import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import java.time.Instant;
import java.time.LocalDate;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/** What all business documents have in common. The number is given by the database. */
@MappedSuperclass
public abstract class Document {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  protected Long id;

  @Generated(event = EventType.INSERT)
  @Column(insertable = false, updatable = false)
  protected String number;

  @Column(updatable = false)
  protected LocalDate docDate;

  @Column(updatable = false)
  protected long createdBy;

  @Column(updatable = false)
  protected Instant createdAt;

  protected Document() {}

  protected Document(LocalDate docDate, BusinessClock clock) {
    this.docDate = docDate;
    this.createdBy = Actor.current().id();
    this.createdAt = clock.now();
  }

  public String number() {
    return number;
  }

  public long id() {
    return id;
  }

  public LocalDate docDate() {
    return docDate;
  }

  public long createdBy() {
    return createdBy;
  }
}
