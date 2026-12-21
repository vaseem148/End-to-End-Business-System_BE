package app.mizan.people;

import app.mizan.shared.BusinessClock;
import app.mizan.shared.Document;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
class PayrollRun extends Document {
  LocalDate month;
  long gross;
  long deductions;
  long net;
  long gratuity;
  LocalDate paidOn;
  @Version int version;

  @OneToMany(cascade = CascadeType.ALL)
  @JoinColumn(name = "run_id", nullable = false, updatable = false)
  @OrderBy("lineNo")
  List<Line> lines = new ArrayList<>();

  protected PayrollRun() {}

  PayrollRun(LocalDate month, LocalDate date, BusinessClock clock) {
    super(date, clock);
    this.month = month;
  }

  void add(Line line) {
    line.lineNo = lines.size() + 1;
    lines.add(line);
    gross += line.gross();
    deductions += line.deductions;
    net = gross - deductions;
    gratuity += line.gratuity;
  }

  @Entity(name = "PayrollRunLine")
  @Table(name = "payroll_line")
  static class Line {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    int lineNo;
    long employeeId;
    long basic;
    long housing;
    long transport;
    long additions;
    int unpaidDays;
    long deductions;
    long net;
    long gratuity;

    protected Line() {}

    Line(Employee employee, long additions, int unpaidDays, long deductions, long gratuity) {
      this.employeeId = employee.id;
      this.basic = employee.basic;
      this.housing = employee.housing;
      this.transport = employee.transport;
      this.additions = additions;
      this.unpaidDays = unpaidDays;
      this.deductions = deductions;
      this.net = gross() - deductions;
      this.gratuity = gratuity;
    }

    final long gross() {
      return basic + housing + transport + additions;
    }
  }
}
