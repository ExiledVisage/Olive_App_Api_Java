package com.olivamore.api.analytics.analytics;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.identity.Permissions;
import com.olivamore.api.shared.web.DataResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Sirket geneli Fabrikalar sayfasi (docs/COMPANY_OVERVIEW.md 2); analiz izniyle, mesai sutunu mesai izniyle. */
@RestController
class CompanyFactoryCompareController {

	private final CompanyFactoryCompare compare;
	private final Permissions permissions;

	CompanyFactoryCompareController(CompanyFactoryCompare compare, Permissions permissions) {
		this.compare = compare;
		this.permissions = permissions;
	}

	@GetMapping("/api/company/factories/compare")
	@PreAuthorize("hasAuthority('company.overview') and hasAuthority('analytics.view')")
	DataResponse<CompanyFactoryCompare.Compare> compare(@RequestParam(required = false) String from,
		@RequestParam(required = false) String to, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(compare.compare(Range.of(from, to), permissions.can(user, "attendance.view")));
	}

}
