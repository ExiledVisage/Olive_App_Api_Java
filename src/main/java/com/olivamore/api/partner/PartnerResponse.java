package com.olivamore.api.partner;

import java.time.LocalDateTime;
import java.util.List;

record PartnerResponse(
	Long id,
	String name,
	String code,
	String taxNumber,
	String taxOffice,
	String phone,
	String email,
	String city,
	String district,
	String address,
	String note,
	boolean isBuyer,
	boolean isSender,
	boolean isCarrier,
	Long customerId,
	boolean isActive,
	List<PartnerSiteResponse> sites,
	LocalDateTime createdAt,
	LocalDateTime updatedAt) {

	static PartnerResponse of(Partner partner) {
		return new PartnerResponse(partner.getId(), partner.getName(), partner.getCode(), partner.getTaxNumber(),
			partner.getTaxOffice(), partner.getPhone(), partner.getEmail(), partner.getCity(), partner.getDistrict(),
			partner.getAddress(), partner.getNote(), partner.isBuyer(), partner.isSender(), partner.isCarrier(),
			partner.getCustomerId(), partner.isActive(),
			partner.getSites().stream().map(PartnerSiteResponse::of).toList(), partner.getCreatedAt(),
			partner.getUpdatedAt());
	}

}
