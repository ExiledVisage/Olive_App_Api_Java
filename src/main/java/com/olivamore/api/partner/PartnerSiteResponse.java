package com.olivamore.api.partner;

import java.math.BigDecimal;

record PartnerSiteResponse(
	Long id,
	Long partnerId,
	String name,
	String city,
	String district,
	String address,
	BigDecimal latitude,
	BigDecimal longitude,
	String note,
	boolean isActive) {

	static PartnerSiteResponse of(PartnerSite site) {
		return new PartnerSiteResponse(site.getId(), site.getPartner().getId(), site.getName(), site.getCity(),
			site.getDistrict(), site.getAddress(), site.getLatitude(), site.getLongitude(), site.getNote(),
			site.isActive());
	}

}
