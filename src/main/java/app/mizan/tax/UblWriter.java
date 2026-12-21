package app.mizan.tax;

import app.mizan.shared.Money;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.util.Map;
import java.util.TreeMap;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import org.jspecify.annotations.Nullable;

/**
 * Writes UBL 2.1 in the style of PINT AE, the profile that the e-invoicing of the UAE is based on.
 * The order of the elements is part of the standard. No accredited provider has validated the
 * result, and nothing is sent anywhere.
 */
final class UblWriter {
  private static final String UBL = "urn:oasis:names:specification:ubl:schema:xsd:";
  private static final String CAC = UBL + "CommonAggregateComponents-2";
  private static final String CBC = UBL + "CommonBasicComponents-2";

  /** The register of tax numbers in the UAE, as ISO 6523 calls it. */
  private static final String UAE_TAX_NUMBERS = "0235";

  /** UN/ECE recommendations 20 and 21. */
  private static final Map<String, String> UNITS =
      Map.of(
          "PIECE", "H87", "BAG", "XBG", "BOX", "XBX", "ROLL", "XRO", "SHEET", "ST", "DRUM", "XDR",
          "LENGTH", "LN");

  private final StringWriter text = new StringWriter();
  private final XMLStreamWriter xml;
  private int depth;

  private UblWriter() throws XMLStreamException {
    xml = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(text);
  }

  static String write(InvoiceFacts f) {
    try {
      var writer = new UblWriter();
      writer.document(f);
      writer.xml.close();
      return writer.text.toString();
    } catch (XMLStreamException e) {
      throw new IllegalStateException(
          "The electronic invoice " + f.number() + " cannot be written", e);
    }
  }

  private void document(InvoiceFacts f) throws XMLStreamException {
    String root = f.creditNote() ? "CreditNote" : "Invoice";
    xml.writeStartDocument("UTF-8", "1.0");
    xml.writeCharacters("\n");
    xml.writeStartElement(root);
    xml.writeDefaultNamespace(UBL + root + "-2");
    xml.writeNamespace("cac", CAC);
    xml.writeNamespace("cbc", CBC);
    depth++;

    value("UBLVersionID", "2.1");
    value("CustomizationID", "urn:peppol:pint:billing-1@ae-1");
    value("ProfileID", "urn:peppol:bis:billing");
    // Eight yes-or-no answers about the kind of sale. The last one is export.
    value("ProfileExecutionID", f.buyer().export() ? "00000001" : "00000000");
    value("ID", f.number());
    value("IssueDate", f.date());
    if (f.creditNote()) {
      value("CreditNoteTypeCode", "381");
    } else {
      value("DueDate", f.dueDate());
      value("InvoiceTypeCode", "380");
    }
    value("DocumentCurrencyCode", "AED");
    if (f.creditOf() != null) {
      open("DiscrepancyResponse");
      value("ReferenceID", f.creditOf().invoice());
      value("Description", f.creditOf().reason());
      close();
    }
    open("OrderReference");
    value("ID", f.order());
    close();
    if (f.creditOf() != null) {
      open("BillingReference");
      open("InvoiceDocumentReference");
      value("ID", f.creditOf().invoice());
      value("IssueDate", f.creditOf().date());
      close();
      close();
    }
    open("DespatchDocumentReference");
    value("ID", f.delivery());
    close();

    seller(f.seller());
    buyer(f.buyer());
    open("Delivery");
    value("ActualDeliveryDate", f.deliveredOn());
    close();
    if (!f.creditNote()) {
      open("PaymentMeans");
      value("PaymentMeansCode", "30"); // credit transfer
      value("PaymentID", f.number());
      open("PayeeFinancialAccount");
      value("ID", f.seller().iban());
      value("Name", f.seller().name());
      close();
      close();
    }
    taxTotal(f);
    open("LegalMonetaryTotal");
    amount("LineExtensionAmount", f.net());
    amount("TaxExclusiveAmount", f.net());
    amount("TaxInclusiveAmount", f.total());
    amount("PayableAmount", f.total());
    close();
    int no = 0;
    for (var line : f.lines()) line(f.creditNote(), ++no, line);

    depth--;
    newLine();
    xml.writeEndElement();
    xml.writeCharacters("\n");
    xml.writeEndDocument();
  }

  private void seller(InvoiceFacts.Seller s) throws XMLStreamException {
    open("AccountingSupplierParty");
    open("Party");
    endpoint(s.trn());
    address(s.address(), s.emirate(), "AE");
    taxScheme(s.trn());
    open("PartyLegalEntity");
    value("RegistrationName", s.name());
    value("CompanyID", s.tradeLicence(), "schemeAgencyID", "TL");
    close();
    contact(s.phone(), null);
    close();
    close();
  }

  private void buyer(InvoiceFacts.Buyer b) throws XMLStreamException {
    open("AccountingCustomerParty");
    open("Party");
    endpoint(b.trn());
    address(b.address(), b.emirate(), b.country());
    taxScheme(b.trn());
    open("PartyLegalEntity");
    value("RegistrationName", b.name());
    close();
    contact(b.phone(), b.email());
    close();
    close();
  }

  /** The first ten digits of the tax number name the company, the other five its registration. */
  private void endpoint(@Nullable String trn) throws XMLStreamException {
    if (InvoiceFacts.isTrn(trn))
      value("EndpointID", trn.substring(0, 10), "schemeID", UAE_TAX_NUMBERS);
  }

  private void address(@Nullable String street, @Nullable String emirate, @Nullable String country)
      throws XMLStreamException {
    open("PostalAddress");
    value("StreetName", street);
    value("CountrySubentity", emirate);
    if (country != null) {
      open("Country");
      value("IdentificationCode", country);
      close();
    }
    close();
  }

  private void taxScheme(@Nullable String trn) throws XMLStreamException {
    if (trn == null) return;
    open("PartyTaxScheme");
    value("CompanyID", trn);
    vat();
    close();
  }

  private void contact(@Nullable String phone, @Nullable String email) throws XMLStreamException {
    if (phone == null && email == null) return;
    open("Contact");
    value("Telephone", phone);
    value("ElectronicMail", email);
    close();
  }

  private void taxTotal(InvoiceFacts f) throws XMLStreamException {
    record Sum(long net, long vat) {
      Sum plus(InvoiceFacts.Line l) {
        return new Sum(net + l.net(), vat + l.vat());
      }
    }
    var byRate = new TreeMap<Integer, Sum>();
    for (var l : f.lines())
      byRate.put(l.vatBp(), byRate.getOrDefault(l.vatBp(), new Sum(0, 0)).plus(l));
    open("TaxTotal");
    amount("TaxAmount", f.vat());
    for (var rate : byRate.entrySet()) {
      open("TaxSubtotal");
      amount("TaxableAmount", rate.getValue().net());
      amount("TaxAmount", rate.getValue().vat());
      category("TaxCategory", rate.getKey());
      close();
    }
    close();
  }

  private void line(boolean creditNote, int no, InvoiceFacts.Line l) throws XMLStreamException {
    open(creditNote ? "CreditNoteLine" : "InvoiceLine");
    value("ID", no);
    value(
        creditNote ? "CreditedQuantity" : "InvoicedQuantity",
        l.qty(),
        "unitCode",
        UNITS.getOrDefault(l.unit(), "H87"));
    amount("LineExtensionAmount", l.net());
    open("Item");
    value("Name", l.name());
    open("SellersItemIdentification");
    value("ID", l.sku());
    close();
    category("ClassifiedTaxCategory", l.vatBp());
    close();
    open("Price");
    amount("PriceAmount", l.unitPrice());
    close();
    // The UAE wants the VAT of every line too, and what the line costs with it.
    open("ItemPriceExtension");
    amount("Amount", l.net() + l.vat());
    open("TaxTotal");
    amount("TaxAmount", l.vat());
    close();
    close();
    close();
  }

  /** S is the standard rate, Z is zero-rated, for example an export. */
  private void category(String element, int vatBp) throws XMLStreamException {
    open(element);
    value("ID", vatBp == 0 ? "Z" : "S");
    value("Percent", BigDecimal.valueOf(vatBp, 2).toPlainString());
    vat();
    close();
  }

  private void vat() throws XMLStreamException {
    open("TaxScheme");
    value("ID", "VAT");
    close();
  }

  private void amount(String name, long fils) throws XMLStreamException {
    value(name, Money.plain(fils), "currencyID", "AED");
  }

  private void open(String name) throws XMLStreamException {
    newLine();
    xml.writeStartElement("cac", name, CAC);
    depth++;
  }

  private void close() throws XMLStreamException {
    depth--;
    newLine();
    xml.writeEndElement();
  }

  /** Writes nothing for a value that is not known: an empty element would be an error. */
  private void value(String name, @Nullable Object value, String... attribute)
      throws XMLStreamException {
    if (value == null || value.toString().isBlank()) return;
    newLine();
    xml.writeStartElement("cbc", name, CBC);
    if (attribute.length > 0) xml.writeAttribute(attribute[0], attribute[1]);
    // XML has no way to write these characters, not even escaped.
    xml.writeCharacters(
        value
            .toString()
            .strip()
            .replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]", ""));
    xml.writeEndElement();
  }

  private void newLine() throws XMLStreamException {
    xml.writeCharacters("\n" + "  ".repeat(depth));
  }
}
