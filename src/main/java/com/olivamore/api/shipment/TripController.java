package com.olivamore.api.shipment;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.ListResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Soforun ekrani: seferleri ve telefonunun konumu. {@code /api/me/} altinda: sofor kapidan cikinca uygulama
 * kilitlenir, seferi acik kalmali (docs/ATTENDANCE.md).
 */
@RestController
class TripController {

	record DepartRequest(BigDecimal grossKg, BigDecimal tareKg) {
	}

	record DeliveredLine(
		@NotNull(message = MessageKeys.REQUIRED)
		Long id,

		@NotNull(message = MessageKeys.REQUIRED)
		@DecimalMin(value = "0", message = MessageKeys.MIN)
		@DecimalMax(value = "999999999", message = MessageKeys.MAX)
		BigDecimal receivedQuantity) {
	}

	/** @param lines bos ise her sey tam teslim @param photo base64 JPEG ya da PNG, istege bagli */
	record DeliverRequest(
		BigDecimal grossKg,
		BigDecimal tareKg,

		@Size(max = 255, message = MessageKeys.SIZE_MAX)
		String receiverName,

		String reason,

		@Valid
		List<DeliveredLine> lines,

		String photo) {

		Trips.Delivery delivery() {
			Map<Long, BigDecimal> quantities = new HashMap<>();
			if (lines != null) {
				lines.forEach(line -> quantities.put(line.id(), line.receivedQuantity()));
			}
			return new Trips.Delivery(grossKg, tareKg, quantities, Texts.trim(receiverName), Texts.trim(reason), photo);
		}
	}

	record PositionsRequest(
		@NotNull(message = MessageKeys.REQUIRED)
		@Size(max = 500, message = MessageKeys.SIZE_MAX)
		List<VehicleTracking.Reading> points) {
	}

	record CollectRequest(
		@DecimalMin(value = "0", inclusive = false, message = MessageKeys.GT)
		@DecimalMax(value = "999999999", message = MessageKeys.MAX)
		BigDecimal estimatedKg) {
	}

	private final Trips trips;
	private final VehicleTracking tracking;

	TripController(Trips trips, VehicleTracking tracking) {
		this.trips = trips;
		this.tracking = tracking;
	}

	@GetMapping("/api/me/trips")
	@PreAuthorize("hasAuthority('shipment.drive')")
	ListResponse<Shipments.Shipment> index(@AuthenticationPrincipal CurrentUser user) {
		return new ListResponse<>(trips.all(user.id()));
	}

	@GetMapping("/api/me/trips/{id}")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<Shipments.Shipment> show(@PathVariable long id, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(trips.get(user.id(), id));
	}

	@PostMapping("/api/me/trips/{id}/depart")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<Shipments.Shipment> depart(@PathVariable long id, @RequestBody DepartRequest request,
		@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(trips.depart(user.id(), id, request.grossKg(), request.tareKg()));
	}

	/** Kendi fabrikamiza varis: konum durur, teslimi fabrika alir. */
	@PostMapping("/api/me/trips/{id}/arrive")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<Shipments.Shipment> arrive(@PathVariable long id, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(trips.arrive(user.id(), id));
	}

	/** Firmaya teslim; teslim alanin adi zorunlu. */
	@PostMapping("/api/me/trips/{id}/deliver")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<Shipments.Shipment> deliver(@PathVariable long id, @Valid @RequestBody DeliverRequest request,
		@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(trips.deliver(user.id(), id, request.delivery()));
	}

	/** Zeytin toplama seferi: durak yuklendi, tahmini kilo istege bagli. */
	@PostMapping("/api/me/trips/{id}/stops/{stopId}/collect")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<Shipments.Shipment> collect(@PathVariable long id, @PathVariable long stopId,
		@Valid @RequestBody CollectRequest request, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(trips.collect(user.id(), id, stopId, request.estimatedKg()));
	}

	/** Durak alinmadi; neden zorunlu. */
	@PostMapping("/api/me/trips/{id}/stops/{stopId}/skip")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<Shipments.Shipment> skip(@PathVariable long id, @PathVariable long stopId,
		@Valid @RequestBody PickupController.SkipRequest request, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(trips.skip(user.id(), id, stopId, Texts.trim(request.reason())));
	}

	@GetMapping("/api/me/trips/{id}/route")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<VehicleTracking.Route> route(@PathVariable long id, @AuthenticationPrincipal CurrentUser user) {
		trips.get(user.id(), id);
		return DataResponse.of(tracking.route(id));
	}

	/** Telefonun biriktirdigi noktalar; {@code tracking} false donunce telefon konum almayi birakir. */
	@PostMapping("/api/me/positions")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<VehicleTracking.Stored> positions(@Valid @RequestBody PositionsRequest request,
		@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(TenantContext.allFactories(TenantContext.company().orElseThrow(),
			() -> tracking.store(user.id(), request.points())));
	}

	/** Konum aydinlatma metni ve soforun onayi. */
	@GetMapping("/api/me/location-notice")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<VehicleTracking.Notice> notice(@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(tracking.notice(user.id()));
	}

	@PutMapping("/api/me/location-notice")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<VehicleTracking.Notice> accept(@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(tracking.accept(user.id()));
	}

	@DeleteMapping("/api/me/location-notice")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<VehicleTracking.Notice> withdraw(@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(tracking.withdraw(user.id()));
	}

}
