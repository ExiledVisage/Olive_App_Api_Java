package com.olivamore.api.analytics.analytics;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.identity.Permissions;
import com.olivamore.api.shared.error.ValidationFailedException;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.web.DataResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Sirket geneli Firmalar sayfasi (docs/COMPANY_OVERVIEW.md 5); her bolum kendi gorme izniyle. */
@RestController
class CompanyPartnersController {

	private static final List<String> KINDS = List.of("supplier", "customer", "carrier");

	private final CompanyPartners partners;
	private final Permissions permissions;

	CompanyPartnersController(CompanyPartners partners, Permissions permissions) {
		this.partners = partners;
		this.permissions = permissions;
	}

	/** {@code ?kind=supplier|customer|carrier&q=} */
	@GetMapping("/api/company/partners")
	@PreAuthorize("hasAuthority('company.overview')")
	DataResponse<CompanyPartners.Partners> list(@RequestParam(required = false) String kind,
		@RequestParam(required = false) String q, @AuthenticationPrincipal CurrentUser user) {
		if (kind != null && !KINDS.contains(kind)) {
			throw ValidationFailedException.of("kind", MessageKeys.IN);
		}
		CompanyPartners.Sections can = new CompanyPartners.Sections(permissions.can(user, "supplier.view"),
			permissions.can(user, "production_batch.price"), permissions.can(user, "customer.view"),
			permissions.can(user, "order.view"), permissions.can(user, "partner.view"));
		return DataResponse.of(partners.partners(kind, q, can));
	}

}
