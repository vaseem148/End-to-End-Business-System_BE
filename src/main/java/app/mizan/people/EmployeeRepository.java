package app.mizan.people;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface EmployeeRepository extends JpaRepository<Employee, Long> {
  List<Employee> findAllByOrderByCode();
}
