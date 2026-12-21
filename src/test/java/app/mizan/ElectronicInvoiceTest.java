package app.mizan;

import static app.mizan.shared.Role.ACCOUNTANT;
import static app.mizan.shared.Role.BUYER;
import static app.mizan.shared.Role.SALES;
import static app.mizan.shared.Role.WAREHOUSE;
import static org.assertj.core.api.Assertions.assertThat;

import com.helger.diagnostics.error.list.ErrorList;
import com.helger.ubl21.UBL21Marshaller;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The structure is checked with the official schemas of UBL 2.1, the rules with our own findings.
 */
@ApiTest
class ElectronicInvoiceTest {
  @Autowired Api api;
  @Autowired TestCompany company;

  @Test
  void anInvoiceIsValidUblAndSaysWhatTheDocumentSays() {
    long product = company.product(10, 60_00, 99_99);
    long customer =
        customer("Bolts & <Nuts> \"Trading\"", "100000000500003", "Unit 5, Example Street", null);
    String invoice = invoice(customer, product, 4, 99_99);

    var answer = api.get(ACCOUNTANT, "/api/tax/electronic-invoices/" + invoice).ok().body();
    assertThat(answer.path("complete").asBoolean()).as(answer.path("findings").toString()).isTrue();
    assertThat(answer.path("fileName").asString()).isEqualTo(invoice + ".xml");
    assertThat(answer.path("customerId").asLong()).isEqualTo(customer);

    var errors = new ErrorList();
    var ubl =
        UBL21Marshaller.invoice().setCollectErrors(errors).read(answer.path("xml").asString());
    assertThat(errors.getAllErrors()).isEmpty();
    assertThat(ubl).isNotNull();
    assertThat(ubl.getIDValue()).isEqualTo(invoice);
    assertThat(ubl.getInvoiceTypeCodeValue()).isEqualTo("380");
    assertThat(ubl.getProfileExecutionIDValue()).isEqualTo("00000000");
    var buyer = ubl.getAccountingCustomerParty().getParty();
    assertThat(buyer.getEndpointID().getSchemeID()).isEqualTo("0235");
    assertThat(buyer.getEndpointIDValue()).isEqualTo("1000000005");
    assertThat(buyer.getPartyLegalEntity().getFirst().getRegistrationNameValue())
        .isEqualTo("Bolts & <Nuts> \"Trading\"");
    var total = ubl.getLegalMonetaryTotal();
    assertThat(total.getTaxExclusiveAmountValue()).isEqualByComparingTo("399.96");
    assertThat(total.getPayableAmountValue()).isEqualByComparingTo("419.96");
    var tax = ubl.getTaxTotal().getFirst();
    assertThat(tax.getTaxAmountValue()).isEqualByComparingTo("20.00");
    assertThat(tax.getTaxSubtotal().getFirst().getTaxCategory().getIDValue()).isEqualTo("S");
    var line = ubl.getInvoiceLine().getFirst();
    assertThat(line.getInvoicedQuantityValue()).isEqualByComparingTo("4");
    assertThat(line.getInvoicedQuantity().getUnitCode()).isEqualTo("H87");
  }

  @Test
  void aCreditNoteNamesItsInvoiceAndItsReason() {
    long product = company.product(10, 60_00, 100_00);
    long customer =
        customer("Full Address Trading", "100000000600003", "Unit 6, Example Street", null);
    String invoice = invoice(customer, product, 4, 100_00);
    var back =
        Map.of(
            "reason", "Two were broken", "restock", false, "lines", List.of(line(product, 2, 0)));
    String note = api.post(ACCOUNTANT, "/api/sales/invoices/" + invoice + "/credit", back).number();

    var answer = api.get(ACCOUNTANT, "/api/tax/electronic-invoices/" + note).ok().body();
    var errors = new ErrorList();
    var ubl =
        UBL21Marshaller.creditNote().setCollectErrors(errors).read(answer.path("xml").asString());
    assertThat(errors.getAllErrors()).isEmpty();
    assertThat(ubl.getCreditNoteTypeCodeValue()).isEqualTo("381");
    assertThat(ubl.getBillingReference().getFirst().getInvoiceDocumentReference().getIDValue())
        .isEqualTo(invoice);
    assertThat(ubl.getDiscrepancyResponse().getFirst().getDescription().getFirst().getValue())
        .isEqualTo("Two were broken");
    assertThat(ubl.getLegalMonetaryTotal().getPayableAmountValue()).isEqualByComparingTo("210.00");
  }

  @Test
  void anExportIsZeroRated() {
    long product = company.product(10, 60_00, 100_00);
    String invoice = invoice(customer("Far Trading", null, "Somewhere", "OM"), product, 1, 100_00);
    var answer = api.get(ACCOUNTANT, "/api/tax/electronic-invoices/" + invoice).ok().body();
    assertThat(answer.path("complete").asBoolean()).isTrue();
    var ubl = UBL21Marshaller.invoice().read(answer.path("xml").asString());
    assertThat(ubl.getProfileExecutionIDValue()).isEqualTo("00000001");
    var category = ubl.getTaxTotal().getFirst().getTaxSubtotal().getFirst().getTaxCategory();
    assertThat(category.getIDValue()).isEqualTo("Z");
    assertThat(category.getPercentValue()).isZero();
    assertThat(
            ubl.getAccountingCustomerParty()
                .getParty()
                .getPostalAddress()
                .getCountry()
                .getIdentificationCodeValue())
        .isEqualTo("OM");
  }

  @Test
  void whatIsMissingIsNamed() {
    long product = company.product(10, 60_00, 100_00);
    String invoice = invoice(customer("Corner Shop", null, null, null), product, 1, 100_00);
    var answer = api.get(SALES, "/api/tax/electronic-invoices/" + invoice).ok().body();
    assertThat(answer.path("complete").asBoolean()).isFalse();
    assertThat(
            answer
                .path("findings")
                .valueStream()
                .filter(f -> !f.path("ok").asBoolean())
                .map(f -> f.path("code").asString()))
        .containsExactly("buyer_trn", "buyer_address");
    // It is still well-formed, and valid as far as the structure goes.
    assertThat(UBL21Marshaller.invoice().read(answer.path("xml").asString())).isNotNull();
  }

  @Test
  void onlyThoseWhoSeeInvoicesSeeThis() {
    api.get(BUYER, "/api/tax/electronic-invoices/INV-1").refused(403, "not_allowed");
    api.get(SALES, "/api/tax/electronic-invoices/INV-1").refused(404, "not_found");
    api.get(SALES, "/api/tax/electronic-invoices/SO-1").refused(404, "not_found");
  }

  private long customer(String name, String trn, String address, String country) {
    var body = new java.util.HashMap<String, Object>();
    body.putAll(
        Map.of(
            "nameEn",
            name,
            "nameAr",
            "اختبار",
            "export",
            country != null,
            "termsDays",
            30,
            "creditLimit",
            100_000_00));
    body.put("trn", trn);
    body.put("address", address);
    body.put("country", country);
    body.put("emirate", country == null ? "SHJ" : null);
    // Sales may enter a customer, but not give credit.
    return api.post(ACCOUNTANT, "/api/customers", body).ok().body().path("id").asLong();
  }

  private String invoice(long customer, long product, int qty, long price) {
    var order =
        Map.of(
            "customerId",
            customer,
            "warehouseId",
            company.quoz,
            "lines",
            List.of(line(product, qty, price)));
    String number = api.post(SALES, "/api/sales/orders", order).number();
    api.post(SALES, "/api/sales/orders/" + number + "/confirm", "").ok();
    var goods = Map.of("lines", List.of(line(product, qty, price)));
    String delivery =
        api.post(WAREHOUSE, "/api/sales/orders/" + number + "/deliver", goods).number();
    return api.post(ACCOUNTANT, "/api/sales/deliveries/" + delivery + "/invoice", "{}").number();
  }

  private static Map<String, Object> line(long product, int qty, long price) {
    return Map.of("productId", product, "qty", qty, "unitPrice", price);
  }
}
