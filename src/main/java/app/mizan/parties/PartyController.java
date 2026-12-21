package app.mizan.parties;

import app.mizan.parties.Parties.Kind;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@Tag(name = "Customers and suppliers")
class PartyController {
  private final Parties parties;

  PartyController(Parties parties) {
    this.parties = parties;
  }

  record PartyCreated(long id) {}

  @PostMapping("/customers")
  @PreAuthorize("hasAnyAuthority('SALES_WRITE', 'INVOICE_WRITE')")
  @ResponseStatus(HttpStatus.CREATED)
  PartyCreated createCustomer(@Valid @RequestBody Parties.SaveParty command) {
    return new PartyCreated(parties.create(Kind.CUSTOMER, command));
  }

  @PutMapping("/customers/{id}")
  @PreAuthorize("hasAnyAuthority('SALES_WRITE', 'INVOICE_WRITE')")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void updateCustomer(@PathVariable long id, @Valid @RequestBody Parties.SaveParty command) {
    parties.update(Kind.CUSTOMER, id, command);
  }

  @PostMapping("/suppliers")
  @PreAuthorize("hasAnyAuthority('PURCHASE_WRITE', 'BILL_WRITE')")
  @ResponseStatus(HttpStatus.CREATED)
  PartyCreated createSupplier(@Valid @RequestBody Parties.SaveParty command) {
    return new PartyCreated(parties.create(Kind.SUPPLIER, command));
  }

  @PutMapping("/suppliers/{id}")
  @PreAuthorize("hasAnyAuthority('PURCHASE_WRITE', 'BILL_WRITE')")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void updateSupplier(@PathVariable long id, @Valid @RequestBody Parties.SaveParty command) {
    parties.update(Kind.SUPPLIER, id, command);
  }
}
