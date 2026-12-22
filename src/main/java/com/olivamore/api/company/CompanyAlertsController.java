package com.olivamore.api.company;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.identity.Permissions;
import com.olivamore.api.shared.web.DataResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Sirket geneli Uyarilar (docs/COMPANY_OVERVIEW.md 7); her tur kendi gorme izniyle. */
@RestController
class CompanyAlertsController {

	private final CompanyAlerts alerts;
	private final Permissions permissions;

	CompanyAlertsController(CompanyAlerts alerts, Permissions permissions) {
		this.alerts = alerts;
		this.permissions = permissions;
	}

	@GetMapping("/api/company/alerts")
	@PreAuthorize("hasAuthority('company.overview')")
	DataResponse<CompanyAlerts.Alerts> show(@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(alerts.alerts(new CompanyAlerts.Sections(permissions.can(user, "storage_unit.view"),
			permissions.can(user, "integration.view"), permissions.can(user, "leave.manage"),
			permissions.can(user, "batch_process.view"), permissions.can(user, "vehicle.view"),
			permissions.can(user, "shipment.view"), permissions.can(user, "attendance.view"))));
	}

}
