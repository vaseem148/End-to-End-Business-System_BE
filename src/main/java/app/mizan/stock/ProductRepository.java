package app.mizan.stock;

import org.springframework.data.jpa.repository.JpaRepository;

interface ProductRepository extends JpaRepository<Product, Long> {
  boolean existsBySkuAndIdNot(String sku, long id);
}
