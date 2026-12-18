package com.olivamore.api.packaging;

import com.olivamore.api.packaging.lot.PackagingLotService;
import com.olivamore.api.packaging.lot.PackagingLotService.ShipmentLot;
import org.springframework.stereotype.Component;

/** Ambalaj lotlarinin sevkiyatla cikisi ve girisi. */
@Component
public class PackagingShipments {

	/** Lotun kunyesi; alan fabrika gonderenin lotunu goremedigi icin yuk satirinda tasinir. */
	public record Lot(long itemId, String lotCode, Long supplierId) {
	}

	private final PackagingLotService lots;

	PackagingShipments(PackagingLotService lots) {
		this.lots = lots;
	}

	public Lot shipOut(long lotId, int quantity, long shipmentLineId, String note, long userId) {
		ShipmentLot lot = lots.shipOut(lotId, quantity, shipmentLineId, note, userId);
		return new Lot(lot.itemId(), lot.lotCode(), lot.supplierId());
	}

	/** Ayni numarali lot varsa ona eklenir. @return giren lot */
	public long receive(Lot lot, int quantity, long shipmentLineId, String note, long userId) {
		return lots.receiveShipment(new ShipmentLot(lot.itemId(), lot.lotCode(), lot.supplierId()), quantity,
			shipmentLineId, note, userId);
	}

}
