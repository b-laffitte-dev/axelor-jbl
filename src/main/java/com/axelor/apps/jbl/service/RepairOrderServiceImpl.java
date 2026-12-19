package com.axelor.apps.jbl.service;

import com.axelor.apps.base.AxelorMessageException;
import com.axelor.apps.base.db.Company;
import com.axelor.apps.base.db.Partner;
import com.axelor.apps.base.db.Product;
import com.axelor.apps.jbl.db.JblInvoice;
import com.axelor.apps.jbl.db.JblInvoiceLine;
import com.axelor.apps.jbl.db.JblQuotation;
import com.axelor.apps.jbl.db.JblQuotationLine;
import com.axelor.apps.jbl.db.JblRepairLine;
import com.axelor.apps.jbl.db.JblRepairOrder;
import com.axelor.apps.jbl.db.JblStockMove;
import com.axelor.apps.jbl.db.JblStockMoveLine;
import com.axelor.apps.jbl.db.repo.JblInvoiceRepository;
import com.axelor.apps.jbl.db.repo.JblQuotationRepository;
import com.axelor.apps.jbl.db.repo.JblRepairOrderRepository;
import com.axelor.apps.jbl.db.repo.JblStockMoveRepository;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.google.inject.persist.Transactional;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Singleton
public class RepairOrderServiceImpl implements RepairOrderService {

  // JblQuotation.statusSelect : 0 = brouillon
  private static final int QUOTATION_STATUS_DRAFT = 0;
  // JblInvoice.statusSelect : 0 = brouillon
  private static final int INVOICE_STATUS_DRAFT = 0;

  @Inject private JblRepairOrderRepository repairOrderRepository;
  @Inject private JblQuotationRepository quotationRepository;
  @Inject private JblInvoiceRepository invoiceRepository;
  @Inject private JblStockMoveRepository stockMoveRepository;
  @Inject private JblStockService stockService;

  private static final int MONEY_SCALE = 2;

  @Override
  public void compute(JblRepairOrder repairOrder) {
    BigDecimal totalHT = BigDecimal.ZERO;
    if (repairOrder.getRepairLineList() != null) {
      for (JblRepairLine line : repairOrder.getRepairLineList()) {
        BigDecimal qty = line.getQuantity() != null ? line.getQuantity() : BigDecimal.ONE;
        BigDecimal pu = line.getUnitPriceHT() != null ? line.getUnitPriceHT() : BigDecimal.ZERO;
        BigDecimal lineTotal = qty.multiply(pu).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        line.setTotalHT(lineTotal);
        totalHT = totalHT.add(lineTotal);
      }
    }
    repairOrder.setTotalHT(totalHT.setScale(MONEY_SCALE, RoundingMode.HALF_UP));
  }

  @Override
  @Transactional(rollbackOn = Exception.class)
  public void startRepair(JblRepairOrder repairOrder) {
    repairOrder.setStatusSelect(STATUS_IN_PROGRESS);
    repairOrderRepository.save(repairOrder);
  }

  @Override
  @Transactional(rollbackOn = Exception.class)
  public void complete(JblRepairOrder repairOrder) throws AxelorMessageException {
    JblStockMove move = consumeParts(repairOrder);
    if (move != null) {
      repairOrder.setStockMove(move);
    }
    repairOrder.setStatusSelect(STATUS_DONE);
    repairOrderRepository.save(repairOrder);
  }

  /**
   * Consomme les pièces détachées de l'OR via un mouvement de stock interne custom
   * (magasin atelier -> atelier), réalisé par JblStockService : le niveau de stock de
   * chaque produit est décrémenté, avec blocage si stock insuffisant.
   */
  private JblStockMove consumeParts(JblRepairOrder repairOrder) throws AxelorMessageException {
    List<JblRepairLine> parts = new ArrayList<>();
    if (repairOrder.getRepairLineList() != null) {
      for (JblRepairLine line : repairOrder.getRepairLineList()) {
        if (line.getLineTypeSelect() != null
            && line.getLineTypeSelect() == LINE_PART
            && line.getProduct() != null) {
          parts.add(line);
        }
      }
    }
    if (parts.isEmpty()) {
      return null;
    }

    Company company = repairOrder.getCompany();

    JblStockMove move = new JblStockMove();
    move.setCompany(company);
    move.setRepairOrder(repairOrder);
    move.setMoveDate(LocalDate.now());
    move.setMoveTypeSelect(JblStockService.MOVE_TYPE_OUT);
    move.setFromLocation("Magasin atelier");
    move.setToLocation("Atelier (pièces consommées)");
    move.setStatusSelect(JblStockService.MOVE_STATUS_DRAFT);

    List<JblStockMoveLine> moveLines = new ArrayList<>();
    for (JblRepairLine line : parts) {
      Product product = line.getProduct();
      BigDecimal qty = line.getQuantity() != null ? line.getQuantity() : BigDecimal.ONE;
      JblStockMoveLine ml = new JblStockMoveLine();
      ml.setStockMove(move);
      ml.setProduct(product);
      ml.setDescription(line.getDescription());
      ml.setQuantity(qty);
      moveLines.add(ml);
    }
    move.setLineList(moveLines);
    move = stockMoveRepository.save(move);
    stockService.realize(move); // décrémente les niveaux de stock, blocage si insuffisant
    return move;
  }

  @Override
  @Transactional(rollbackOn = Exception.class)
  public JblInvoice createInvoice(JblRepairOrder repairOrder) throws AxelorMessageException {
    Partner partner = repairOrder.getPartner();
    Company company = repairOrder.getCompany();

    JblInvoice invoice = new JblInvoice();
    invoice.setPartner(partner);
    invoice.setCompany(company);
    invoice.setRepairOrder(repairOrder);
    invoice.setInvoiceDate(LocalDate.now());
    invoice.setDueDate(LocalDate.now().plusDays(30));
    invoice.setStatusSelect(INVOICE_STATUS_DRAFT);

    BigDecimal totalHT = BigDecimal.ZERO;
    List<JblInvoiceLine> lines = new ArrayList<>();
    if (repairOrder.getRepairLineList() != null) {
      for (JblRepairLine line : repairOrder.getRepairLineList()) {
        Product product = line.getProduct();
        BigDecimal qty = line.getQuantity() != null ? line.getQuantity() : BigDecimal.ONE;
        BigDecimal pu = line.getUnitPriceHT() != null ? line.getUnitPriceHT() : BigDecimal.ZERO;
        JblInvoiceLine il = new JblInvoiceLine();
        il.setInvoice(invoice);
        il.setProduct(product);
        il.setDescription(line.getDescription());
        il.setQuantity(qty);
        il.setUnitPriceHT(pu);
        il.setTotalHT(qty.multiply(pu).setScale(MONEY_SCALE, RoundingMode.HALF_UP));
        totalHT = totalHT.add(il.getTotalHT());
        lines.add(il);
      }
    }
    invoice.setLineList(lines);
    invoice.setTotalHT(totalHT.setScale(MONEY_SCALE, RoundingMode.HALF_UP));
    computeTotals(invoice);
    invoice = invoiceRepository.save(invoice);

    repairOrder.setInvoice(invoice);
    repairOrderRepository.save(repairOrder);
    return invoice;
  }

  @Override
  @Transactional(rollbackOn = Exception.class)
  public JblQuotation createQuotation(JblRepairOrder repairOrder) throws AxelorMessageException {
    Partner partner = repairOrder.getPartner();
    Company company = repairOrder.getCompany();

    JblQuotation quotation = new JblQuotation();
    quotation.setPartner(partner);
    quotation.setCompany(company);
    quotation.setRepairOrder(repairOrder);
    quotation.setQuotationDate(LocalDate.now());
    quotation.setValidityDate(LocalDate.now().plusDays(30));
    quotation.setStatusSelect(QUOTATION_STATUS_DRAFT);

    BigDecimal totalHT = BigDecimal.ZERO;
    List<JblQuotationLine> lines = new ArrayList<>();
    if (repairOrder.getRepairLineList() != null) {
      for (JblRepairLine line : repairOrder.getRepairLineList()) {
        Product product = line.getProduct();
        BigDecimal qty = line.getQuantity() != null ? line.getQuantity() : BigDecimal.ONE;
        BigDecimal pu = line.getUnitPriceHT() != null ? line.getUnitPriceHT() : BigDecimal.ZERO;
        JblQuotationLine ql = new JblQuotationLine();
        ql.setQuotation(quotation);
        ql.setProduct(product);
        ql.setDescription(line.getDescription());
        ql.setQuantity(qty);
        ql.setUnitPriceHT(pu);
        ql.setTotalHT(qty.multiply(pu).setScale(MONEY_SCALE, RoundingMode.HALF_UP));
        totalHT = totalHT.add(ql.getTotalHT());
        lines.add(ql);
      }
    }
    quotation.setLineList(lines);
    quotation.setTotalHT(totalHT.setScale(MONEY_SCALE, RoundingMode.HALF_UP));
    computeTotals(quotation);
    quotation = quotationRepository.save(quotation);

    repairOrder.setQuotation(quotation);
    repairOrderRepository.save(repairOrder);
    return quotation;
  }

  /** Calcule TVA et TTC d'un devis à partir de son totalHT et de son taux de TVA. */
  private void computeTotals(JblQuotation quotation) {
    computeVatAndTtc(
        quotation.getTotalHT(), quotation.getVatRate(),
        quotation::setTotalVAT, quotation::setTotalTTC);
  }

  /** Calcule TVA et TTC d'une facture à partir de son totalHT et de son taux de TVA. */
  private void computeTotals(JblInvoice invoice) {
    computeVatAndTtc(
        invoice.getTotalHT(), invoice.getVatRate(),
        invoice::setTotalVAT, invoice::setTotalTTC);
  }

  private void computeVatAndTtc(
      BigDecimal totalHT, BigDecimal vatRate,
      java.util.function.Consumer<BigDecimal> setVat,
      java.util.function.Consumer<BigDecimal> setTtc) {
    BigDecimal ht = totalHT != null ? totalHT : BigDecimal.ZERO;
    BigDecimal rate = vatRate != null ? vatRate : BigDecimal.ZERO;
    BigDecimal vat = ht.multiply(rate).divide(new BigDecimal("100"), MONEY_SCALE, RoundingMode.HALF_UP);
    setVat.accept(vat);
    setTtc.accept(ht.add(vat).setScale(MONEY_SCALE, RoundingMode.HALF_UP));
  }

  @Override
  @Transactional(rollbackOn = Exception.class)
  public void markInvoiced(JblRepairOrder repairOrder) {
    repairOrder.setStatusSelect(STATUS_INVOICED);
    repairOrderRepository.save(repairOrder);
  }

  @Override
  @Transactional(rollbackOn = Exception.class)
  public void cancel(JblRepairOrder repairOrder) {
    repairOrder.setStatusSelect(STATUS_CANCELED);
    repairOrderRepository.save(repairOrder);
  }
}
