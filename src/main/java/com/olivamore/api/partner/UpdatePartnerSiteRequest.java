package com.olivamore.api.partner;

import com.olivamore.api.shared.json.Patch;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** {@code null} gelen alan degismez; {@code Patch} alanlar {@code null} ile temizlenebilir. */
record UpdatePartnerSiteRequest(
	@Size(max = 255, message = MessageKeys.SIZE_MAX)
	String name,

	Patch<@Size(max = 100, message = MessageKeys.SIZE_MAX) String> city,

	Patch<@Size(max = 100, message = MessageKeys.SIZE_MAX) String> district,

	Patch<String> address,

	Patch<@DecimalMin(value = "-90", message = MessageKeys.BETWEEN_90)
		@DecimalMax(value = "90", message = MessageKeys.BETWEEN_90) BigDecimal> latitude,

	Patch<@DecimalMin(value = "-180", message = MessageKeys.BETWEEN_180)
		@DecimalMax(value = "180", message = MessageKeys.BETWEEN_180) BigDecimal> longitude,

	Patch<String> note,

	Boolean isActive) {

	UpdatePartnerSiteRequest {
		name = Texts.trim(name);
		city = Texts.trim(city);
		district = Texts.trim(district);
		address = Texts.trim(address);
		note = Texts.trim(note);
	}

}
