package com.axelor.apps.jbl.service;

import com.axelor.apps.base.AxelorMessageException;
import com.axelor.apps.base.db.Company;
import com.axelor.apps.base.db.Product;
import com.axelor.apps.base.db.repo.TraceBackRepository;
import com.axelor.apps.jbl.db.JblStockLevel;
import com.axelor.apps.jbl.db.JblStockMove;
import com.axelor.apps.jbl.db.JblStockMoveLine;
import com.axelor.apps.jbl.db.repo.JblStockLevelRepository;
import com.axelor.apps.jbl.db.repo.JblStockMoveRepository;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.google.inject.persist.Transactional;
import java.math.BigDecimal;

@Singleton
public class JblStockServiceImpl implements JblStockService {

  @Inject private JblStockMoveRepository stockMoveRepository;
  @Inject private JblStockLevelRepository stockLevelRepository;

  /**
   * Calcul pur de la nouvelle quantité en stock.
   * Entrée : current + qty. Sortie : current − qty, lève une exception si négatif.
   */
  static BigDecimal computeNewQuantity(BigDecimal current, BigDecimal qty, int moveTypeSelect,
      String productName) throws AxelorMessageException {
    BigDecimal cur = current != null ? current : BigDecimal.ZERO;
    BigDecimal q = qty != null ? qty : BigDecimal.ZERO;
    if (moveTypeSelect == MOVE_TYPE_IN) {
      return cur.add(q);
    }
    BigDecimal result = cur.subtract(q);
    if (result.signum() < 0) {
      throw new AxelorMessageException(
          TraceBackRepository.CATEGORY_INCONSISTENCY,
          "Stock insuffisant pour le produit « " + productName + " » : disponible " + cur
              + ", demandé " + q);
    }
    return result;
  }

  @Override
  @Transactional(rollbackOn = Exception.class)
  public void realize(JblStockMove move) throws AxelorMessageException {
    if (move.getStatusSelect() != null && move.getStatusSelect() == MOVE_STATUS_DONE) {
      return; // déjà réalisé, idempotent
    }
    if (move.getLineList() != null) {
      for (JblStockMoveLine line : move.getLineList()) {
        Product product = line.getProduct();
        JblStockLevel level = getOrCreateLevel(product, move.getCompany());
        BigDecimal newQty =
            computeNewQuantity(
                level.getQuantity(), line.getQuantity(), move.getMoveTypeSelect(),
                product != null ? product.getName() : "?");
        level.setQuantity(newQty);
        stockLevelRepository.save(level);
      }
    }
    move.setStatusSelect(MOVE_STATUS_DONE);
    stockMoveRepository.save(move);
  }

  @Override
  public JblStockLevel getOrCreateLevel(Product product, Company company) {
    JblStockLevel level =
        company != null
            ? stockLevelRepository
                .all()
                .filter("self.product = ?1 AND self.company = ?2", product, company)
                .fetchOne()
            : stockLevelRepository
                .all()
                .filter("self.product = ?1 AND self.company IS NULL", product)
                .fetchOne();
    if (level == null) {
      level = new JblStockLevel();
      level.setProduct(product);
      level.setCompany(company);
      level.setQuantity(BigDecimal.ZERO);
      level = stockLevelRepository.save(level);
    }
    return level;
  }
}
