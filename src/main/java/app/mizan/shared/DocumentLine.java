package app.mizan.shared;

import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

@MappedSuperclass
public abstract class DocumentLine {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  protected Long id;

  @Column(updatable = false)
  protected int lineNo;

  @Column(updatable = false)
  protected long productId;

  protected DocumentLine() {}

  protected DocumentLine(int lineNo, long productId) {
    this.lineNo = lineNo;
    this.productId = productId;
  }

  public long id() {
    return id;
  }

  public long productId() {
    return productId;
  }
}
