package com.olivamore.api.shipment;

import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * Toplama seferinin butun bilgisi (olusturma ve duzenleme ayni). {@code release_mode} ve {@code weighing_mode}
 * verilmezse fabrikanin varsayilani ({@link Pickups}).
 */
record PickupRequest(
	Long vehicleId,

	@Size(max = 20, message = MessageKeys.SIZE_MAX)
	String vehiclePlate,

	Long driverUserId,

	@Size(max = 255, message = MessageKeys.SIZE_MAX)
	String driverName,

	@Size(max = 30, message = MessageKeys.SIZE_MAX)
	String driverPhone,

	LocalDateTime plannedAt,

	String note,

	String releaseMode,

	String weighingMode,

	@Valid
	@NotEmpty(message = MessageKeys.REQUIRED)
	@Size(max = 50, message = MessageKeys.SIZE_MAX)
	List<@NotNull(message = MessageKeys.REQUIRED) Stop> stops) {

	PickupRequest {
		vehiclePlate = Texts.trim(vehiclePlate);
		vehiclePlate = vehiclePlate == null ? null : vehiclePlate.replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
		driverName = Texts.trim(driverName);
		driverPhone = Texts.trim(driverPhone);
		note = Texts.trim(note);
		releaseMode = Texts.trim(releaseMode);
		weighingMode = Texts.trim(weighingMode);
	}

	/** @param id yalniz duzenlemede, kalan durak @param batchCode bos ise sefer numarasindan uretilir */
	record Stop(
		Long id,

		@NotNull(message = MessageKeys.REQUIRED)
		Long supplierId,

		Long supplierFieldId,

		@NotNull(message = MessageKeys.REQUIRED)
		Long productionLineId,

		@NotNull(message = MessageKeys.REQUIRED)
		Long productionProductTypeId,

		@Size(max = 255, message = MessageKeys.SIZE_MAX)
		String batchCode,

		@DecimalMin(value = "0", inclusive = false, message = MessageKeys.GT)
		@DecimalMax(value = "999999999", message = MessageKeys.MAX)
		BigDecimal estimatedKg,

		String note) {

		Stop {
			batchCode = Texts.trim(batchCode);
			note = Texts.trim(note);
		}
	}

}
