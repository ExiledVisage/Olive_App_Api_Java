package com.olivamore.api.production;

import com.olivamore.api.identity.CurrentUser;

import java.math.BigDecimal;
import java.util.List;

/**
 * Henuz yolda olan teslimatlar (docs/FACTORY_NETWORK.md 7): parti sefer acilirken {@code on_road} durumuyla olusur,
 * varis tartimiyla bugunku akisa girer. O ana dek varis zamani ve kilosu yoktur; takvim, liste ve analiz saymaz.
 */
public interface ExpectedDeliveries {

	record Expected(String batchCode, List<Long> inputProductionProductTypeIds, Long productionLineId, Long supplierId,
		Long supplierFieldId, String note) {
	}

	/**
	 * Yoldaki partiyi acar; kurallar parti acmanin kurallari.
	 *
	 * @param path dogrulama hatalarinin alan on eki ({@code stops.0.})
	 * @return parti id
	 */
	long expect(Expected expected, String truckPlate, String path, CurrentUser user);

	/** Varis: kantar kilosu yazilir, parti {@code pending} olur, kantar asamasi tamamlanir. */
	void receive(long batchId, BigDecimal quantityKg, String weighingSlipNo, String truckPlate, CurrentUser user);

	/** Alinmayan duragin partisi silinir. */
	void discard(long batchId);

}
