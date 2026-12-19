package com.axelor.apps.jbl.web;

import com.axelor.apps.base.AxelorMessageException;
import com.axelor.apps.jbl.db.JblStockMove;
import com.axelor.apps.jbl.db.repo.JblStockMoveRepository;
import com.axelor.apps.jbl.service.JblStockService;
import com.axelor.rpc.ActionRequest;
import com.axelor.rpc.ActionResponse;
import com.axelor.rpc.Context;
import com.google.inject.Inject;
import java.time.LocalDate;

public class JblStockMoveController {

  @Inject private JblStockService stockService;
  @Inject private JblStockMoveRepository stockMoveRepository;

  /** Valeurs par défaut à la création d'un mouvement de stock. */
  public void onNew(ActionRequest request, ActionResponse response) {
    JblStockMove move = request.getContext().asType(JblStockMove.class);
    move.setMoveDate(LocalDate.now());
    move.setStatusSelect(JblStockService.MOVE_STATUS_DRAFT);
    if (move.getMoveTypeSelect() == null) {
      move.setMoveTypeSelect(JblStockService.MOVE_TYPE_IN);
    }
  }

  /** Réalise le mouvement : met à jour les niveaux de stock, puis statut « Réalisé ». */
  public void realize(ActionRequest request, ActionResponse response) throws AxelorMessageException {
    stockService.realize(findMove(request));
    response.setReload(true);
  }

  /** Charge le mouvement depuis l'id du contexte (REST) ou via le proxy (web client). */
  private JblStockMove findMove(ActionRequest request) {
    Context ctx = request.getContext();
    Object id = ctx != null ? ctx.get("id") : null;
    if (id != null) {
      return stockMoveRepository.find(Long.valueOf(String.valueOf(id)));
    }
    return ctx.asType(JblStockMove.class);
  }
}
