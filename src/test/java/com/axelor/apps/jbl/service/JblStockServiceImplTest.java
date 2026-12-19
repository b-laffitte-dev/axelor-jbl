package com.axelor.apps.jbl.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.axelor.apps.base.AxelorMessageException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/**
 * Tests unitaires de la logique pure de {@link JblStockServiceImpl#computeNewQuantity} :
 * aucune dépendance Guice ni base de données requise.
 */
class JblStockServiceImplTest {

  @Test
  void entree_ajouteLaQuantite() throws AxelorMessageException {
    BigDecimal result =
        JblStockServiceImpl.computeNewQuantity(
            new BigDecimal("5"), new BigDecimal("3"), JblStockService.MOVE_TYPE_IN, "Vis");
    assertEquals(0, new BigDecimal("8").compareTo(result));
  }

  @Test
  void entree_stockInitialNull_demarreAZero() throws AxelorMessageException {
    BigDecimal result =
        JblStockServiceImpl.computeNewQuantity(
            null, new BigDecimal("4"), JblStockService.MOVE_TYPE_IN, "Vis");
    assertEquals(0, new BigDecimal("4").compareTo(result));
  }

  @Test
  void sortie_decrementeLaQuantite() throws AxelorMessageException {
    BigDecimal result =
        JblStockServiceImpl.computeNewQuantity(
            new BigDecimal("5"), new BigDecimal("3"), JblStockService.MOVE_TYPE_OUT, "Vis");
    assertEquals(0, new BigDecimal("2").compareTo(result));
  }

  @Test
  void sortie_quantiteNull_demandeZero() throws AxelorMessageException {
    BigDecimal result =
        JblStockServiceImpl.computeNewQuantity(
            new BigDecimal("5"), null, JblStockService.MOVE_TYPE_OUT, "Vis");
    assertEquals(0, new BigDecimal("5").compareTo(result));
  }

  @Test
  void sortie_stockInsuffisant_leveException() {
    assertThrows(
        AxelorMessageException.class,
        () ->
            JblStockServiceImpl.computeNewQuantity(
                new BigDecimal("1"), new BigDecimal("3"), JblStockService.MOVE_TYPE_OUT, "Vis"));
  }

  @Test
  void sortie_stockExact_rameneAZeroSansErreur() throws AxelorMessageException {
    BigDecimal result =
        JblStockServiceImpl.computeNewQuantity(
            new BigDecimal("3"), new BigDecimal("3"), JblStockService.MOVE_TYPE_OUT, "Vis");
    assertEquals(0, BigDecimal.ZERO.compareTo(result));
  }
}
