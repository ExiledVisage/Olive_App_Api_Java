package com.olivamore.api.shipment;

import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * Sevkiyatin butun bilgisi (olusturma ve duzenleme ayni; gelmeyen alan bosalir). Secili fabrika hep bir uctur:
 * {@code from_partner_id} gelirse alan, gelmezse gonderen. Satirda kaynak id'leri yalniz gonderen fabrikadan cikan
 * yukte; firmadan gelende ve {@code other} turunde aciklama ve birim yazilir. Firmadan gelen dokmede urun tipi, hazir
 * urunde urun, ambalajda kalem secilir (stoga girecegi icin); aciklama ve birim ondan gelir.
 */
record ShipmentRequest(
	/** Siparisten acilan sevkiyat; varis verilmezse siparisin musterisinin firmasi. */
	Long orderId,

	Long fromPartnerId,
	Long fromSiteId,
	Long toFactoryId,
	Long toPartnerId,
	Long toSiteId,
	Long vehicleId,

	@Size(max = 20, message = MessageKeys.SIZE_MAX)
	String vehiclePlate,

	Long driverUserId,

	@Size(max = 255, message = MessageKeys.SIZE_MAX)
	String driverName,

	@Size(max = 30, message = MessageKeys.SIZE_MAX)
	String driverPhone,

	@Size(max = 255, message = MessageKeys.SIZE_MAX)
	String carrierName,

	/** Kargonun takip numarasi ya da baglantisi; varsa plaka ve sofor aranmaz. */
	@Size(max = 255, message = MessageKeys.SIZE_MAX)
	String trackingNumber,

	LocalDateTime plannedAt,

	String note,

	@DecimalMin(value = "0", message = MessageKeys.MIN)
	@DecimalMax(value = "100", message = MessageKeys.MAX)
	BigDecimal lossPercentLimit,

	@Min(value = 0, message = MessageKeys.MIN)
	Integer lossPieceLimit,

	@Valid
	List<Line> lines) {

	ShipmentRequest {
		vehiclePlate = Texts.trim(vehiclePlate);
		vehiclePlate = vehiclePlate == null ? null : vehiclePlate.replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
		driverName = Texts.trim(driverName);
		driverPhone = Texts.trim(driverPhone);
		carrierName = Texts.trim(carrierName);
		trackingNumber = Texts.trim(trackingNumber);
		note = Texts.trim(note);
		lines = lines == null ? List.of() : lines;
	}

	/** Siparisin sevkiyatinda varis siparisten gelir. */
	ShipmentRequest toPartner(long partnerId) {
		return new ShipmentRequest(orderId, null, null, null, partnerId, toSiteId, vehicleId, vehiclePlate, driverUserId,
			driverName, driverPhone, carrierName, trackingNumber, plannedAt, note, lossPercentLimit, lossPieceLimit, lines);
	}

	record Line(
		@NotBlank(message = MessageKeys.REQUIRED)
		String kind,

		Long materialId,
		Long finishedProductId,
		Long slotId,
		Long packagingLotId,
		Long productionProductTypeId,
		Long packagingItemId,

		/** Siparisin sevkiyatinda kalem; hazir urunde raf secilmez (hazirlanirken alindi). */
		Long orderItemId,

		@Size(max = 255, message = MessageKeys.SIZE_MAX)
		String description,

		@NotNull(message = MessageKeys.REQUIRED)
		@DecimalMin(value = "0", inclusive = false, message = MessageKeys.GT)
		@DecimalMax(value = "999999999", message = MessageKeys.MAX)
		BigDecimal quantity,

		@Size(max = 20, message = MessageKeys.SIZE_MAX)
		String unit) {

		Line {
			kind = Texts.trim(kind);
			description = Texts.trim(description);
			unit = Texts.trim(unit);
		}
	}

}
