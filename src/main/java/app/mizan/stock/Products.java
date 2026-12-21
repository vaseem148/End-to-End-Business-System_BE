package app.mizan.stock;

import app.mizan.shared.BusinessRule;
import app.mizan.shared.Money;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.Collection;
import java.util.HashSet;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Products {
  private final ProductRepository products;

  Products(ProductRepository products) {
    this.products = products;
  }

  public record SaveProduct(
      @NotBlank @Pattern(regexp = "[A-Za-z0-9-]{2,20}") String sku,
      @NotBlank @Size(max = 120) String nameEn,
      @NotBlank @Size(max = 120) String nameAr,
      @NotBlank @Pattern(regexp = "CEMENT|STEEL|TILES|PIPES|ELECTRICAL|PAINT|TOOLS|FIXINGS")
          String category,
      @NotBlank @Pattern(regexp = "BAG|PIECE|BOX|ROLL|SHEET|DRUM|LENGTH") String unit,
      @Positive @Max(Money.MAX_PRICE) long salePrice,
      @Positive @Max(Money.MAX_PRICE) long purchasePrice,
      @Nullable Long supplierId,
      @PositiveOrZero @Max(1_000_000) int reorderPoint,
      @Positive @Max(1_000_000) int reorderQty) {}

  @Transactional
  public long create(SaveProduct command) {
    requireFreeSku(command.sku(), 0);
    return products.save(new Product(command)).id;
  }

  @Transactional
  public void update(long id, SaveProduct command) {
    Product product = products.findById(id).orElseThrow(() -> BusinessRule.notFound("product"));
    requireFreeSku(command.sku(), id);
    product.apply(command);
  }

  /** Every product on a new document has to exist. */
  @Transactional(readOnly = true)
  public void requireAll(Collection<Long> ids) {
    long found = products.findAllById(ids).stream().filter(p -> p.active).count();
    if (found != new HashSet<>(ids).size()) throw BusinessRule.notFound("product");
  }

  private void requireFreeSku(String sku, long except) {
    if (products.existsBySkuAndIdNot(sku.strip().toUpperCase(), except)) {
      throw BusinessRule.conflict("sku_taken", "Another product has this code already.");
    }
  }
}
