package com.olivamore.api.partner;

import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

record CreatePartnerRequest(
	@NotBlank(message = MessageKeys.REQUIRED)
	@Size(max = 255, message = MessageKeys.SIZE_MAX)
	String name,

	@NotBlank(message = MessageKeys.REQUIRED)
	@Size(max = 50, message = MessageKeys.SIZE_MAX)
	String code,

	/** VKN (10 hane) ya da TCKN (11 hane). */
	@Pattern(regexp = "[0-9]{10,11}", message = MessageKeys.TAX_NUMBER)
	String taxNumber,

	@Size(max = 100, message = MessageKeys.SIZE_MAX)
	String taxOffice,

	@Size(max = 50, message = MessageKeys.SIZE_MAX)
	String phone,

	@Email(message = MessageKeys.EMAIL)
	@Size(max = 255, message = MessageKeys.SIZE_MAX)
	String email,

	@Size(max = 100, message = MessageKeys.SIZE_MAX)
	String city,

	@Size(max = 100, message = MessageKeys.SIZE_MAX)
	String district,

	String address,

	String note,

	Boolean isBuyer,

	Boolean isSender,

	Boolean isCarrier,

	Boolean isActive,

	List<@Valid CreatePartnerSiteRequest> sites) {

	CreatePartnerRequest {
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
