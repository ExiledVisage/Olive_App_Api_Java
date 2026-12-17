package com.olivamore.api.partner;

import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

record CreatePartnerSiteRequest(
	@NotBlank(message = MessageKeys.REQUIRED)
	@Size(max = 255, message = MessageKeys.SIZE_MAX)
	String name,

	@Size(max = 100, message = MessageKeys.SIZE_MAX)
	String city,

	@Size(max = 100, message = MessageKeys.SIZE_MAX)
	String district,

	String address,

	@DecimalMin(value = "-90", message = MessageKeys.BETWEEN_90)
	@DecimalMax(value = "90", message = MessageKeys.BETWEEN_90)
	BigDecimal latitude,

	@DecimalMin(value = "-180", message = MessageKeys.BETWEEN_180)
	@DecimalMax(value = "180", message = MessageKeys.BETWEEN_180)
	BigDecimal longitude,

	String note,

	Boolean isActive) {

	CreatePartnerSiteRequest {
		name = Texts.trim(name);
		city = Texts.trim(city);
		district = Texts.trim(district);
		address = Texts.trim(address);
		note = Texts.trim(note);
	}

}
