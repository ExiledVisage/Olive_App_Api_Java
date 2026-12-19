package com.olivamore.api.shipment;

import com.olivamore.api.finishedproduct.ShelfOperations;
import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.inventory.MaterialAttribute;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.Texts;
import com.olivamore.api.shared.validation.ValidationErrors;
import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.ListResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Sevkiyatlar (docs/FACTORY_NETWORK.md 4); hangi ucun neyi yapabildigini {@link Shipments} denetler. */
@RestController
class ShipmentController {

	record DepartRequest(BigDecimal grossKg, BigDecimal tareKg) {
	}

	/** Firmadan gelen yukun olculen ozelligi. */
	record ReceivedAttribute(
		@NotNull(message = MessageKeys.REQUIRED)
		Long productionProductAttributeDefinitionId,

		Boolean valueBoolean,

		Long valueInteger,

		BigDecimal valueDecimal,

		String valueText) {

		MaterialAttribute attribute() {
			return new MaterialAttribute(productionProductAttributeDefinitionId, null, null, valueBoolean, valueInteger,
				valueDecimal, valueText, null);
		}
	}

	/** Hazir urunun konacagi raf ve adet. */
	record PlacementRequest(
		@NotNull(message = MessageKeys.REQUIRED)
		Long slotId,

		@NotNull(message = MessageKeys.REQUIRED)
		@Min(value = 1, message = MessageKeys.MIN)
		@Max(value = 999_999_999, message = MessageKeys.MAX)
		Integer quantity) {
	}

	/**
	 * Yalniz fabrikamiza gelende: @param storageUnitId dokmenin girecegi tank, {@code placements} hazir urunun raflari
	 * (toplami gelen adet), {@code lotCode} firmadan gelen ambalajin lot numarasi
	 */
	record ReceivedLine(
		@NotNull(message = MessageKeys.REQUIRED)
		Long id,

		@NotNull(message = MessageKeys.REQUIRED)
		@DecimalMin(value = "0", message = MessageKeys.MIN)
		@DecimalMax(value = "999999999", message = MessageKeys.MAX)
		BigDecimal receivedQuantity,

		Long storageUnitId,

		@Valid
		List<ReceivedAttribute> attributeValues,

		@Valid
		List<PlacementRequest> placements,

		@Size(max = 100, message = MessageKeys.SIZE_MAX)
		String lotCode) {

		Shipments.Received received() {
			return new Shipments.Received(receivedQuantity, storageUnitId, attributeValues == null ? List.of()
				: attributeValues.stream().map(ReceivedAttribute::attribute).toList(), placements == null ? List.of()
				: placements.stream().map(p -> new ShelfOperations.Placement(p.slotId(), p.quantity())).toList(),
				Texts.trim(lotCode));
		}
	}

	record DeliverRequest(
		BigDecimal grossKg,
		BigDecimal tareKg,

		@Size(max = 255, message = MessageKeys.SIZE_MAX)
		String receiverName,

		String reason,

		@Valid
		List<ReceivedLine> lines) {

		DeliverRequest {
			receiverName = Texts.trim(receiverName);
			reason = Texts.trim(reason);
			lines = lines == null ? List.of() : lines;
		}
	}

	private final Shipments shipments;
	private final ShipmentSources sources;
	private final ShipmentLimits limits;
	private final ShipmentOptions options;

	ShipmentController(Shipments shipments, ShipmentSources sources, ShipmentLimits limits,
		ShipmentOptions options) {
		this.shipments = shipments;
		this.sources = sources;
		this.limits = limits;
		this.options = options;
	}

	/** {@code ?direction=outgoing|incoming}, {@code ?status=open|preparing|in_transit|delivered|cancelled},
	 * virgulle birden cok. */
	@GetMapping("/api/shipments")
	@PreAuthorize("hasAuthority('shipment.view')")
	ListResponse<Shipments.Shipment> index(@RequestParam(required = false) String direction,
		@RequestParam(required = false) List<String> status, @RequestParam(required = false) String search,
		@RequestParam(name = "order_id", required = false) Long orderId) {
		return new ListResponse<>(shipments.all(direction, status, search, orderId));
	}

	@GetMapping("/api/shipments/{id}")
	@PreAuthorize("hasAuthority('shipment.view')")
	DataResponse<Shipments.Shipment> show(@PathVariable long id) {
		return DataResponse.of(shipments.get(id));
	}

	@GetMapping("/api/shipment-options")
	@PreAuthorize("hasAuthority('shipment.create')")
	DataResponse<ShipmentOptions.Options> options() {
		return DataResponse.of(options.get());
	}

	/** Siparisten sevkiyat formu: kalemler ve gonderilmemis miktarlari. */
	@GetMapping("/api/shipment-orders/{orderId}")
	@PreAuthorize("hasAuthority('shipment.create')")
	DataResponse<Shipments.OrderPlan> order(@PathVariable long orderId,
		@RequestParam(name = "shipment_id", required = false) Long shipmentId) {
		return DataResponse.of(shipments.plan(orderId, shipmentId));
	}

	/** Secili fabrikada gonderilebilecekler: {@code ?kind=bulk|product|packaging}. */
	@GetMapping("/api/shipment-sources")
	@PreAuthorize("hasAuthority('shipment.create')")
	ListResponse<ShipmentSources.Source> sources(@RequestParam String kind) {
		if (!ShipmentSources.STOCKED.contains(kind)) {
			ValidationErrors errors = new ValidationErrors();
			errors.add("kind", MessageKeys.IN);
			errors.throwIfAny();
		}
		return new ListResponse<>(sources.of(kind));
	}

	@GetMapping("/api/shipment-limits")
	@PreAuthorize("hasAuthority('shipment.view')")
	DataResponse<ShipmentLimits.Limits> limits() {
		return DataResponse.of(limits.get());
	}

	@PutMapping("/api/shipment-limits")
	@PreAuthorize("hasAuthority('factory.manage')")
	DataResponse<ShipmentLimits.Limits> updateLimits(@Valid @RequestBody ShipmentLimits.Limits request) {
		return DataResponse.of(limits.set(request));
	}

	@PostMapping("/api/shipments")
	@PreAuthorize("hasAuthority('shipment.create')")
	ResponseEntity<DataResponse<Shipments.Shipment>> store(@Valid @RequestBody ShipmentRequest request,
		@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.created(shipments.create(request, user.id()));
	}

	@PutMapping("/api/shipments/{id}")
	@PreAuthorize("hasAuthority('shipment.create')")
	DataResponse<Shipments.Shipment> update(@PathVariable long id, @Valid @RequestBody ShipmentRequest request) {
		return DataResponse.of(shipments.update(id, request));
	}

	@PostMapping("/api/shipments/{id}/depart")
	@PreAuthorize("hasAuthority('shipment.create')")
	DataResponse<Shipments.Shipment> depart(@PathVariable long id, @RequestBody DepartRequest request,
		@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(shipments.depart(id, request.grossKg(), request.tareKg(), user.id()));
	}

	/** Teslim formu: dokmenin tanklari, hazir urunun raflari; firmadan gelende ozellikler ve lot numarasi. */
	@GetMapping("/api/shipments/{id}/receiving")
	@PreAuthorize("hasAuthority('shipment.receive')")
	ListResponse<Shipments.ReceivingLine> receiving(@PathVariable long id) {
		return new ListResponse<>(shipments.receiving(id));
	}

	@PostMapping("/api/shipments/{id}/deliver")
	@PreAuthorize("hasAuthority('shipment.receive')")
	DataResponse<Shipments.Shipment> deliver(@PathVariable long id, @Valid @RequestBody DeliverRequest request,
		@AuthenticationPrincipal CurrentUser user) {
		Map<Long, Shipments.Received> received = new HashMap<>();
		request.lines().forEach(line -> received.put(line.id(), line.received()));
		return DataResponse.of(shipments.deliver(id, request.grossKg(), request.tareKg(), received,
			request.receiverName(), request.reason(), user.id()));
	}

	@PostMapping("/api/shipments/{id}/cancel")
	@PreAuthorize("hasAuthority('shipment.create')")
	DataResponse<Shipments.Shipment> cancel(@PathVariable long id, @AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(shipments.cancel(id, user.id()));
	}

}
