package com.olivamore.api.vehicle;

import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Aracin butun bilgisi (olusturma ve duzenleme ayni; gelmeyen alan bosalir). Aidiyete uymayan alanlar yok sayilir:
 * fabrika yalniz {@code factory}, firma {@code partner} ve {@code rented}, kiralama bilgisi {@code rented} icin.
 */
record VehicleRequest(
	@NotBlank(message = MessageKeys.REQUIRED)
	@Size(max = 20, message = MessageKeys.SIZE_MAX)
	String plate,

	@NotNull(message = MessageKeys.REQUIRED)
	Long vehicleTypeId,

	@Size(max = 100, message = MessageKeys.SIZE_MAX)
	String name,

	@DecimalMin(value = "0", inclusive = false, message = MessageKeys.GT)
	BigDecimal capacityKg,

	@DecimalMin(value = "0", inclusive = false, message = MessageKeys.GT)
	BigDecimal capacityLiters,

	@NotBlank(message = MessageKeys.REQUIRED)
	String ownerType,

	Long factoryId,

	Long partnerId,

	@Size(max = 255, message = MessageKeys.SIZE_MAX)
	String rentedFrom,

	LocalDate rentalEndsOn,

	LocalDate inspectionUntil,

	LocalDate insuranceUntil,

	String note,

	Boolean isActive) {

	VehicleRequest {
		plate = plate == null ? null : Texts.trim(plate).replaceAll("\\s+", " ").toUpperCase(java.util.Locale.ROOT);
		name = Texts.trim(name);
		ownerType = Texts.trim(ownerType);
		rentedFrom = Texts.trim(rentedFrom);
		note = Texts.trim(note);
	}

}
