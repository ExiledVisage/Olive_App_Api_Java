package com.olivamore.api.partner;

import com.olivamore.api.shared.json.Patch;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** {@code null} gelen alan degismez; {@code Patch} alanlar {@code null} ile temizlenebilir. */
record UpdatePartnerRequest(
	@Size(max = 255, message = MessageKeys.SIZE_MAX)
	String name,

	@Size(max = 50, message = MessageKeys.SIZE_MAX)
	String code,

	Patch<@Pattern(regexp = "[0-9]{10,11}", message = MessageKeys.TAX_NUMBER) String> taxNumber,

	Patch<@Size(max = 100, message = MessageKeys.SIZE_MAX) String> taxOffice,

	Patch<@Size(max = 50, message = MessageKeys.SIZE_MAX) String> phone,

	Patch<@Email(message = MessageKeys.EMAIL) @Size(max = 255, message = MessageKeys.SIZE_MAX) String> email,

	Patch<@Size(max = 100, message = MessageKeys.SIZE_MAX) String> city,

	Patch<@Size(max = 100, message = MessageKeys.SIZE_MAX) String> district,

	Patch<String> address,

	Patch<String> note,

	Boolean isBuyer,

	Boolean isSender,

	Boolean isCarrier,

	Boolean isActive) {

	UpdatePartnerRequest {
		name = Texts.trim(name);
		code = Texts.trim(code);
		taxNumber = Texts.trim(taxNumber);
		taxOffice = Texts.trim(taxOffice);
		phone = Texts.trim(phone);
		email = Texts.trim(email);
		city = Texts.trim(city);
		district = Texts.trim(district);
		address = Texts.trim(address);
		note = Texts.trim(note);
	}

}
