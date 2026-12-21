package app.mizan.stock;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

@Entity
class Product {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  Long id;

  String sku;
  String nameEn;
  String nameAr;
  String category;
  String unit;
  long salePrice;
  long purchasePrice;
  Long supplierId;
  int reorderPoint;
  int reorderQty;
  boolean active = true;

  protected Product() {}

  Product(Products.SaveProduct command) {
    apply(command);
  }

  final void apply(Products.SaveProduct command) {
    sku = command.sku().strip().toUpperCase();
    nameEn = command.nameEn().strip();
    nameAr = command.nameAr().strip();
    category = command.category();
    unit = command.unit();
    salePrice = command.salePrice();
    purchasePrice = command.purchasePrice();
    supplierId = command.supplierId();
    reorderPoint = command.reorderPoint();
    reorderQty = command.reorderQty();
  }
}
