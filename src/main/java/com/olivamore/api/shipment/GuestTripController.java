package com.olivamore.api.shipment;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.validation.Texts;
import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.PublicPage;
import com.olivamore.api.shared.web.throttle.Limit;
import com.olivamore.api.shared.web.throttle.NamedLimiter;
import com.olivamore.api.shared.web.throttle.Throttle;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Hesabi olmayan soforun baglantisi: fabrikanin verdigi adres ve adresin girissiz uclari. Tarayicidaki sayfa ile
 * uygulamanin misafir ekrani ayni uclari kullanir; yetki yalniz adresteki anahtardir.
 */
@RestController
class GuestTripController {

	private static final String GUEST = "/api/public/{company}/trips/{token}";

	/** Tasiyicilarin ortak IP'si yuzunden asil sinir anahtar basina. */
	@Component
	static class Limiter implements NamedLimiter {

		@Override
		public String name() {
			return "guest-trip";
		}

		@Override
		public List<Limit> limits(HttpServletRequest request) {
			String[] parts = request.getRequestURI().split("/");
			String token = parts.length > 5 ? parts[5] : "";
			return List.of(Limit.perMinute(600, "guest-trip:ip:" + request.getRemoteAddr()),
				Limit.perMinute(90, "guest-trip:" + token));
		}
	}

	private final GuestTrips trips;
	private final CompanyDirectory companies;
	private final String page;

	GuestTripController(GuestTrips trips, CompanyDirectory companies) {
		this.trips = trips;
		this.companies = companies;
		try {
			this.page = new ClassPathResource("pages/driver-trip.html").getContentAsString(StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	@GetMapping("/api/shipments/{id}/driver-link")
	@PreAuthorize("hasAuthority('shipment.create')")
	DataResponse<GuestTrips.Link> shipmentLink(@PathVariable long id) {
		return DataResponse.of(trips.link(id, false));
	}

	@PutMapping("/api/shipments/{id}/driver-link")
	@PreAuthorize("hasAuthority('shipment.create')")
	DataResponse<GuestTrips.Link> openShipment(@PathVariable long id, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(trips.open(id, false, user.id()));
	}

	/** Cevap 204. */
	@DeleteMapping("/api/shipments/{id}/driver-link")
	@PreAuthorize("hasAuthority('shipment.create')")
	ResponseEntity<Void> closeShipment(@PathVariable long id) {
		trips.close(id, false);
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/api/pickups/{id}/driver-link")
	@PreAuthorize("hasAuthority('production_batch.create')")
	DataResponse<GuestTrips.Link> pickupLink(@PathVariable long id) {
		return DataResponse.of(trips.link(id, true));
	}

	@PutMapping("/api/pickups/{id}/driver-link")
	@PreAuthorize("hasAuthority('production_batch.create')")
	DataResponse<GuestTrips.Link> openPickup(@PathVariable long id, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(trips.open(id, true, user.id()));
	}

	/** Cevap 204. */
	@DeleteMapping("/api/pickups/{id}/driver-link")
	@PreAuthorize("hasAuthority('production_batch.create')")
	ResponseEntity<Void> closePickup(@PathVariable long id) {
		trips.close(id, true);
		return ResponseEntity.noContent().build();
	}

	/** Sayfa bos gelir, seferi kendisi okur: mesajlasma uygulamasinin onizlemesi baglantiyi acilmis gostermesin. */
	@GetMapping(GUEST)
	@Throttle("guest-trip")
	ResponseEntity<String> page() {
		return PublicPage.response(Optional.of(page));
	}

	@GetMapping(GUEST + "/trip")
	@Throttle("guest-trip")
	DataResponse<Shipments.Shipment> show(@PathVariable String company, @PathVariable String token) {
		return at(company, () -> trips.get(token));
	}

	@PostMapping(GUEST + "/depart")
	@Throttle("guest-trip")
	DataResponse<Shipments.Shipment> depart(@PathVariable String company, @PathVariable String token,
		@RequestBody TripController.DepartRequest request) {
		return at(company, () -> trips.depart(token, request.grossKg(), request.tareKg()));
	}

	@PostMapping(GUEST + "/arrive")
	@Throttle("guest-trip")
	DataResponse<Shipments.Shipment> arrive(@PathVariable String company, @PathVariable String token) {
		return at(company, () -> trips.arrive(token));
	}

	@PostMapping(GUEST + "/deliver")
	@Throttle("guest-trip")
	DataResponse<Shipments.Shipment> deliver(@PathVariable String company, @PathVariable String token,
		@Valid @RequestBody TripController.DeliverRequest request) {
		return at(company, () -> trips.deliver(token, request.delivery()));
	}

	@PostMapping(GUEST + "/stops/{stopId}/collect")
	@Throttle("guest-trip")
	DataResponse<Shipments.Shipment> collect(@PathVariable String company, @PathVariable String token,
		@PathVariable long stopId, @Valid @RequestBody TripController.CollectRequest request) {
		return at(company, () -> trips.collect(token, stopId, request.estimatedKg()));
	}

	@PostMapping(GUEST + "/stops/{stopId}/skip")
	@Throttle("guest-trip")
	DataResponse<Shipments.Shipment> skip(@PathVariable String company, @PathVariable String token,
		@PathVariable long stopId, @Valid @RequestBody PickupController.SkipRequest request) {
		return at(company, () -> trips.skip(token, stopId, Texts.trim(request.reason())));
	}

	@GetMapping(GUEST + "/route")
	@Throttle("guest-trip")
	DataResponse<VehicleTracking.Route> route(@PathVariable String company, @PathVariable String token) {
		return at(company, () -> trips.route(token));
	}

	@PostMapping(GUEST + "/positions")
	@Throttle("guest-trip")
	DataResponse<VehicleTracking.Stored> positions(@PathVariable String company, @PathVariable String token,
		@Valid @RequestBody TripController.PositionsRequest request) {
		return at(company, () -> trips.positions(token, request.points()));
	}

	@GetMapping(GUEST + "/notice")
	@Throttle("guest-trip")
	DataResponse<VehicleTracking.Notice> notice(@PathVariable String company, @PathVariable String token) {
		return at(company, () -> trips.notice(token));
	}

	@PutMapping(GUEST + "/notice")
	@Throttle("guest-trip")
	DataResponse<VehicleTracking.Notice> accept(@PathVariable String company, @PathVariable String token) {
		return at(company, () -> trips.accept(token, true));
	}

	@DeleteMapping(GUEST + "/notice")
	@Throttle("guest-trip")
	DataResponse<VehicleTracking.Notice> withdraw(@PathVariable String company, @PathVariable String token) {
		return at(company, () -> trips.accept(token, false));
	}

	private <T> DataResponse<T> at(String company, Supplier<T> work) {
		TenantContext.Company found = companies.findBySlug(company).filter(TenantContext.Company::active)
			.orElseThrow(() -> new ModelNotFoundException("DriverLink", 0L));
		return DataResponse.of(TenantContext.allFactories(found, work));
	}

}
