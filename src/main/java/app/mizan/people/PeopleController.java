package app.mizan.people;

import app.mizan.ledger.Commands;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/people")
@Tag(name = "People")
class PeopleController {
  private final Employees employees;
  private final Payroll payroll;
  private final Commands commands;

  PeopleController(Employees employees, Payroll payroll, Commands commands) {
    this.employees = employees;
    this.payroll = payroll;
    this.commands = commands;
  }

  record EmployeeCreated(long id) {}

  @PostMapping("/employees")
  @PreAuthorize("hasAuthority('PEOPLE_WRITE')")
  @ResponseStatus(HttpStatus.CREATED)
  EmployeeCreated hire(@Valid @RequestBody Employees.SaveEmployee command) {
    return new EmployeeCreated(employees.hire(command));
  }

  @PutMapping("/employees/{id}")
  @PreAuthorize("hasAuthority('PEOPLE_WRITE')")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void updateEmployee(@PathVariable long id, @Valid @RequestBody Employees.SaveEmployee command) {
    employees.update(id, command);
  }

  @PostMapping("/payroll")
  @PreAuthorize("hasAuthority('PEOPLE_WRITE')")
  Commands.Done runPayroll(
      @Valid @RequestBody Payroll.RunPayroll command,
      @RequestParam(defaultValue = "false") boolean preview) {
    return commands.run(preview, () -> payroll.run(command));
  }

  @PostMapping("/payroll/{number}/pay")
  @PreAuthorize("hasAuthority('PEOPLE_WRITE')")
  Commands.Done paySalaries(
      @PathVariable String number, @Valid @RequestBody Payroll.PaySalaries command) {
    return commands.run(false, () -> payroll.pay(number, command));
  }

  @GetMapping("/payroll/{number}/salary-file")
  @PreAuthorize("hasAuthority('PEOPLE_READ')")
  ResponseEntity<String> salaryFile(@PathVariable String number) {
    var file = payroll.salaryFile(number);
    return ResponseEntity.ok()
        .contentType(MediaType.TEXT_PLAIN)
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(file.name()).build().toString())
        .body(file.content());
  }
}
