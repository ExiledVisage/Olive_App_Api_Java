package com.olivamore.api.company;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.identity.Permissions;
import com.olivamore.api.shared.web.DataResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Sirket geneli Satis ve stok sayfasi (docs/COMPANY_OVERVIEW.md 6); her bolum kendi gorme izniyle. */
@RestController
class CompanySalesController {

	private final CompanySales sales;
	private final Permissions permissions;

	CompanySalesController(CompanySales sales, Permissions permissions) {
		this.sales = sales;
		this.permissions = permissions;
	}

	@GetMapping("/api/company/sales")
	@PreAuthorize("hasAuthority('company.overview')")
	DataResponse<CompanySales.Sales> show(@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(sales.sales(new CompanySales.Sections(permissions.can(user, "order.view"),
			permissions.can(user, "finished_product_storage.view"), permissions.can(user, "storage_unit.view"),
			permissions.can(user, "integration.view"))));
	}

}
