package com.olivamore.api.shipment;

import com.olivamore.api.shared.web.ListResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sirket geneli Araclar sayfasi (docs/COMPANY_OVERVIEW.md 3): fabrika secmeden butun araclar ve soforler. Arac
 * gorme izni ister; yuk {@code shipment.view}, konum {@code vehicle.track} ister, yoksa bos gelir.
 */
@RestController
class CompanyFleetController {

	private final CompanyFleet fleet;

	CompanyFleetController(CompanyFleet fleet) {
		this.fleet = fleet;
	}

	@GetMapping("/api/company/vehicles")
	@PreAuthorize("hasAuthority('company.overview') and hasAuthority('vehicle.view')")
	ListResponse<VehicleStatuses.Status> vehicles(Authentication user) {
		return new ListResponse<>(fleet.vehicles(has(user, "shipment.view"), has(user, "vehicle.track")));
	}

	@GetMapping("/api/company/drivers")
	@PreAuthorize("hasAuthority('company.overview') and hasAuthority('vehicle.view')")
	ListResponse<CompanyFleet.Driver> drivers(Authentication user) {
		return new ListResponse<>(fleet.drivers(has(user, "vehicle.track")));
	}

	private static boolean has(Authentication user, String permission) {
		return user.getAuthorities().stream().anyMatch(a -> permission.equals(a.getAuthority()));
	}

}
