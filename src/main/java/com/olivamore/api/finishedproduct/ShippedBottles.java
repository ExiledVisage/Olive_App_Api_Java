package com.olivamore.api.finishedproduct;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * Sevk edilen siselerin gelebilecegi dolumlar. Rafta hangi sisenin hangi dolumdan oldugu tutulmaz: rafin son
 * bosalmasindan cikisa kadar giren dolumlarin hepsi doner (aktarma ve fabrikalar arasi sevkiyat izlenir).
 */
public interface ShippedBottles {

	record Value(String label, BigDecimal value) {
	}

	/** @param batchIds dolumun yaginin geldigi partiler */
	record Filling(long runId, LocalDateTime filledAt, List<Value> values, Set<Long> batchIds) {
	}

	/** Raftan dogrudan sevk edilen satir. */
	List<Filling> ofShipmentLine(long shipmentLineId);

	/** Siparis icin raftan alinan siseler. */
	List<Filling> ofOrder(long orderId, long productId);

}
