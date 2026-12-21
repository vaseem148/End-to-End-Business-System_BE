package app.mizan.stock;

import app.mizan.ledger.Commands;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stock")
@Tag(name = "Stock")
class StockController {
  private final Products products;
  private final Warehousing warehousing;
  private final Commands commands;

  StockController(Products products, Warehousing warehousing, Commands commands) {
    this.products = products;
    this.warehousing = warehousing;
    this.commands = commands;
  }

  record ProductCreated(long id) {}

  @PostMapping("/products")
  @PreAuthorize("hasAuthority('PURCHASE_WRITE')")
  @ResponseStatus(HttpStatus.CREATED)
  ProductCreated createProduct(@Valid @RequestBody Products.SaveProduct command) {
    return new ProductCreated(products.create(command));
  }

  @PutMapping("/products/{id}")
  @PreAuthorize("hasAuthority('PURCHASE_WRITE')")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void updateProduct(@PathVariable long id, @Valid @RequestBody Products.SaveProduct command) {
    products.update(id, command);
  }

  @PostMapping("/transfers")
  @PreAuthorize("hasAuthority('STOCK_WRITE')")
  Commands.Done transfer(
      @Valid @RequestBody Warehousing.Transfer command,
      @RequestParam(defaultValue = "false") boolean preview) {
    return commands.run(preview, () -> warehousing.transfer(command));
  }

  @PostMapping("/counts")
  @PreAuthorize("hasAuthority('STOCK_WRITE')")
  Commands.Done count(
      @Valid @RequestBody Warehousing.Count command,
      @RequestParam(defaultValue = "false") boolean preview) {
    return commands.run(preview, () -> warehousing.count(command));
  }
}
