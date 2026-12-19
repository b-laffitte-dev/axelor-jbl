package com.axelor.apps.jbl.web;

import com.axelor.apps.base.AxelorMessageException;
import com.axelor.apps.jbl.db.JblInvoice;
import com.axelor.apps.jbl.db.JblQuotation;
import com.axelor.apps.jbl.db.JblRepairOrder;
import com.axelor.apps.jbl.db.repo.JblRepairOrderRepository;
import com.axelor.apps.jbl.service.RepairOrderService;
import com.axelor.auth.db.User;
import com.axelor.meta.schema.actions.ActionView;
import com.axelor.rpc.ActionRequest;
import com.axelor.rpc.ActionResponse;
import com.axelor.rpc.Context;
import com.google.inject.Inject;
import java.time.LocalDate;

public class JblRepairOrderController {

  @Inject private RepairOrderService repairOrderService;
  @Inject private JblRepairOrderRepository repairOrderRepository;

  /** Valeurs par défaut à la création d'un OR (le n° est posé par le repository via Sequence). */
  public void onNew(ActionRequest request, ActionResponse response) {
    JblRepairOrder repairOrder = request.getContext().asType(JblRepairOrder.class);
    repairOrder.setReceptionDate(LocalDate.now());
    repairOrder.setStatusSelect(RepairOrderService.STATUS_DRAFT);
    User user = request.getUser();
    if (user != null && user.getActiveCompany() != null) {
      repairOrder.setCompany(user.getActiveCompany());
    }
  }

  public void compute(ActionRequest request, ActionResponse response) {
    JblRepairOrder repairOrder = findOrder(request);
    repairOrderService.compute(repairOrder);
    repairOrderRepository.save(repairOrder); // persisté aussi hors UI (REST)
    response.setReload(true);
  }

  public void startRepair(ActionRequest request, ActionResponse response) {
    repairOrderService.startRepair(findOrder(request));
    response.setReload(true);
  }

  public void complete(ActionRequest request, ActionResponse response) throws AxelorMessageException {
    repairOrderService.complete(findOrder(request));
    response.setReload(true);
  }

  /** Génère la facture (JblInvoice) depuis l'OR terminé et ouvre la facture créée. */
  public void createInvoice(ActionRequest request, ActionResponse response)
      throws AxelorMessageException {
    JblRepairOrder repairOrder = findOrder(request);
    JblInvoice invoice = repairOrderService.createInvoice(repairOrder);
    response.setReload(true);
    response.setView(
        ActionView.define("Facture " + invoice.getName())
            .model("com.axelor.apps.jbl.db.JblInvoice")
            .add("form", "jbl-invoice-form")
            .param("forceEdit", "true")
            .context("_showRecord", String.valueOf(invoice.getId()))
            .map());
  }

  /** Génère le devis (JblQuotation) depuis l'OR et ouvre le devis créé. */
  public void createQuotation(ActionRequest request, ActionResponse response)
      throws AxelorMessageException {
    JblRepairOrder repairOrder = findOrder(request);
    JblQuotation quotation = repairOrderService.createQuotation(repairOrder);
    response.setReload(true);
    response.setView(
        ActionView.define("Devis " + quotation.getName())
            .model("com.axelor.apps.jbl.db.JblQuotation")
            .add("form", "jbl-quotation-form")
            .param("forceEdit", "true")
            .context("_showRecord", String.valueOf(quotation.getId()))
            .map());
  }

  public void cancel(ActionRequest request, ActionResponse response) {
    repairOrderService.cancel(findOrder(request));
    response.setReload(true);
  }

  /** Charge l'OR depuis l'id du contexte (REST) ou via le proxy (web client). */
  private JblRepairOrder findOrder(ActionRequest request) {
    Context ctx = request.getContext();
    Object id = ctx != null ? ctx.get("id") : null;
    if (id != null) {
      return repairOrderRepository.find(Long.valueOf(String.valueOf(id)));
    }
    return ctx.asType(JblRepairOrder.class);
  }
}
