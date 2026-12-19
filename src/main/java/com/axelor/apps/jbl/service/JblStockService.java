package com.axelor.apps.jbl.service;

import com.axelor.apps.base.AxelorMessageException;
import com.axelor.apps.base.db.Company;
import com.axelor.apps.base.db.Product;
import com.axelor.apps.jbl.db.JblStockLevel;
import com.axelor.apps.jbl.db.JblStockMove;

public interface JblStockService {

  // JblStockMove.moveTypeSelect (miroir de jbl.stock.move.type.select)
  int MOVE_TYPE_IN = 0;   // entrée (réception fournisseur)
  int MOVE_TYPE_OUT = 1;  // sortie (consommation)

  // JblStockMove.statusSelect
  int MOVE_STATUS_DRAFT = 0;
  int MOVE_STATUS_DONE = 1;

  /**
   * Réalise un mouvement de stock : applique l'impact de chaque ligne sur le niveau de stock
   * du produit (entrée = +, sortie = −), puis passe le mouvement en « Réalisé ».
   * Lève une AxelorMessageException si le stock est insuffisant en sortie.
   */
  void realize(JblStockMove move) throws AxelorMessageException;

  /** Retourne le niveau de stock courant du produit (créé à 0 si absent). */
  JblStockLevel getOrCreateLevel(Product product, Company company);
}
