package com.olivamore.api.shipment;

import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.ListResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Canli harita, sevkiyatin rotasi, teslim fotografi ve konum saklama suresi. {@code vehicle.track} sirketin butun
 * araclarini gorur, yalniz secili fabrikaninkileri degil.
 */
@RestController
class TrackingController {

	private final VehicleTracking tracking;
	private final ShipmentPhotos photos;
	private final VehicleStatuses statuses;

	TrackingController(VehicleTracking tracking, ShipmentPhotos photos, VehicleStatuses statuses) {
		this.tracking = tracking;
		this.photos = photos;
		this.statuses = statuses;
	}

	/** Her arac su an ne yapiyor; yuk {@code shipment.view}, konum {@code vehicle.track} ister. */
	@GetMapping("/api/vehicle-statuses")
	@PreAuthorize("hasAuthority('vehicle.view')")
	ListResponse<VehicleStatuses.Status> statuses(Authentication user) {
		return new ListResponse<>(statuses.all(has(user, "shipment.view"), has(user, "vehicle.track")));
	}

	private static boolean has(Authentication user, String permission) {
		return user.getAuthorities().stream().anyMatch(a -> permission.equals(a.getAuthority()));
	}

	@GetMapping("/api/vehicle-positions")
	@PreAuthorize("hasAuthority('vehicle.track')")
	ListResponse<VehicleTracking.Live> live() {
		return new ListResponse<>(tracking.live());
	}

	@GetMapping("/api/shipments/{id}/route")
	@PreAuthorize("hasAuthority('vehicle.track')")
	DataResponse<VehicleTracking.Route> route(@PathVariable long id) {
		return DataResponse.of(tracking.route(id));
	}

	@GetMapping("/api/shipments/{id}/photo")
	@PreAuthorize("hasAuthority('shipment.view')")
	DataResponse<ShipmentPhotos.Photo> photo(@PathVariable long id) {
		return DataResponse.of(photos.get(id));
	}

	@GetMapping("/api/tracking-settings")
	@PreAuthorize("hasAuthority('vehicle.track')")
	DataResponse<VehicleTracking.Settings> settings() {
		return DataResponse.of(tracking.settings());
	}

	@PutMapping("/api/tracking-settings")
	@PreAuthorize("hasAuthority('factory.manage')")
	DataResponse<VehicleTracking.Settings> updateSettings(@Valid @RequestBody VehicleTracking.Settings request) {
		return DataResponse.of(tracking.update(request));
	}

}
