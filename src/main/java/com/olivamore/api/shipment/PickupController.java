package com.olivamore.api.shipment;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.ListResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

/**
 * Zeytin toplama seferleri ({@link Pickups}). Sefer parti actigi icin izinler partininki: partiyi goren gorur, parti
 * acabilen yurutur. Soforun uclari {@link TripController}'da.
 */
@RestController
class PickupController {

	record WeighedStop(
		@NotNull(message = MessageKeys.REQUIRED)
		Long id,

		@NotNull(message = MessageKeys.REQUIRED)
		@DecimalMin(value = "0", inclusive = false, message = MessageKeys.GT)
		@DecimalMax(value = "999999999", message = MessageKeys.MAX)
		BigDecimal quantityKg,

		@Size(max = 255, message = MessageKeys.SIZE_MAX)
		String weighingSlipNo) {
	}

	/** @param totalKg yalniz toplam tartimda: aracin net kilosu */
	record WeighRequest(
		@DecimalMin(value = "0", inclusive = false, message = MessageKeys.GT)
		@DecimalMax(value = "999999999", message = MessageKeys.MAX)
		BigDecimal totalKg,

		@Size(max = 255, message = MessageKeys.SIZE_MAX)
		String weighingSlipNo,

		@Valid
		List<@NotNull(message = MessageKeys.REQUIRED) WeighedStop> stops) {

		List<Pickups.StopWeight> weights() {
			return stops == null ? List.of() : stops.stream()
				.map(s -> new Pickups.StopWeight(s.id(), s.quantityKg(), Texts.trim(s.weighingSlipNo()))).toList();
		}
	}

	record SkipRequest(
		@Size(max = 255, message = MessageKeys.SIZE_MAX)
		String reason) {
	}

	record Options(List<ShipmentOptions.VehicleOption> vehicles, List<ShipmentOptions.DriverOption> drivers,
		Pickups.Settings settings) {
	}

	private final Pickups pickups;
	private final Shipments shipments;
	private final ShipmentOptions options;

	PickupController(Pickups pickups, Shipments shipments, ShipmentOptions options) {
		this.pickups = pickups;
		this.shipments = shipments;
		this.options = options;
	}

	/** {@code ?status=open|preparing|in_transit|delivered|cancelled}; en yeni 100. */
	@GetMapping("/api/pickups")
	@PreAuthorize("hasAuthority('production_batch.view')")
	ListResponse<Shipments.Shipment> index(@RequestParam(required = false) String status) {
		return new ListResponse<>(shipments.pickups(status));
	}

	@GetMapping("/api/pickups/{id}")
	@PreAuthorize("hasAuthority('production_batch.view')")
	DataResponse<Shipments.Shipment> show(@PathVariable long id) {
		return DataResponse.of(pickups.get(id));
	}

	/** Formun araclari, soforleri ve fabrikanin varsayilanlari. */
	@GetMapping("/api/pickup-options")
	@PreAuthorize("hasAuthority('production_batch.create')")
	DataResponse<Options> options() {
		return DataResponse.of(new Options(options.vehicles(), options.drivers(), pickups.settings()));
	}

	@PutMapping("/api/pickup-settings")
	@PreAuthorize("hasAuthority('factory.manage')")
	DataResponse<Pickups.Settings> updateSettings(@RequestBody Pickups.Settings request) {
		return DataResponse.of(pickups.update(request));
	}

	@PostMapping("/api/pickups")
	@PreAuthorize("hasAuthority('production_batch.create')")
	ResponseEntity<DataResponse<Shipments.Shipment>> store(@Valid @RequestBody PickupRequest request,
		@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.created(pickups.create(request, user));
	}

	@PutMapping("/api/pickups/{id}")
	@PreAuthorize("hasAuthority('production_batch.create')")
	DataResponse<Shipments.Shipment> update(@PathVariable long id, @Valid @RequestBody PickupRequest request,
		@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(pickups.update(id, request, user));
	}

	/** Uygulamayi kullanmayan sofor icin fabrika isaretler. */
	@PostMapping("/api/pickups/{id}/depart")
	@PreAuthorize("hasAuthority('production_batch.create')")
	DataResponse<Shipments.Shipment> depart(@PathVariable long id, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(pickups.depart(id, user.id()));
	}

	@PostMapping("/api/pickups/{id}/weigh")
	@PreAuthorize("hasAuthority('production_batch.create')")
	DataResponse<Shipments.Shipment> weigh(@PathVariable long id, @Valid @RequestBody WeighRequest request,
		@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(pickups.weigh(id, request.totalKg(), Texts.trim(request.weighingSlipNo()),
			request.weights(), user));
	}

	@PostMapping("/api/pickups/{id}/stops/{stopId}/skip")
	@PreAuthorize("hasAuthority('production_batch.create')")
	DataResponse<Shipments.Shipment> skip(@PathVariable long id, @PathVariable long stopId,
		@Valid @RequestBody SkipRequest request, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(pickups.skip(id, stopId, Texts.trim(request.reason()), user.id()));
	}

	@PostMapping("/api/pickups/{id}/complete")
	@PreAuthorize("hasAuthority('production_batch.create')")
	DataResponse<Shipments.Shipment> complete(@PathVariable long id, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(pickups.complete(id, user));
	}

	@PostMapping("/api/pickups/{id}/cancel")
	@PreAuthorize("hasAuthority('production_batch.create')")
	DataResponse<Shipments.Shipment> cancel(@PathVariable long id, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(pickups.cancel(id, user.id()));
	}

}
