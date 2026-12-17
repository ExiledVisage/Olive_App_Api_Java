package com.olivamore.api.vehicle;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.ListResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Araclar, turleri, kabin QR'i ve binis (docs/FACTORY_NETWORK.md 3). */
@RestController
class VehicleController {

	record TypeRequest(String name) {
	}

	record BoardRequest(String code) {
	}

	private final Vehicles vehicles;
	private final VehicleBoardings boardings;

	VehicleController(Vehicles vehicles, VehicleBoardings boardings) {
		this.vehicles = vehicles;
		this.boardings = boardings;
	}

	@GetMapping("/api/vehicle-types")
	@PreAuthorize("hasAuthority('vehicle.view')")
	ListResponse<Vehicles.Type> types() {
		return new ListResponse<>(vehicles.types());
	}

	@PostMapping("/api/vehicle-types")
	@PreAuthorize("hasAuthority('vehicle.manage')")
	ResponseEntity<DataResponse<Vehicles.Type>> storeType(@RequestBody TypeRequest request) {
		return DataResponse.created(vehicles.createType(request.name()));
	}

	/** {@code ?factory_id} o fabrikanin araclari. */
	@GetMapping("/api/vehicles")
	@PreAuthorize("hasAuthority('vehicle.view')")
	ListResponse<Vehicles.Vehicle> index(@RequestParam(name = "is_active", required = false) Boolean isActive,
		@RequestParam(name = "factory_id", required = false) Long factoryId,
		@RequestParam(required = false) String search) {
		return new ListResponse<>(vehicles.all(isActive, factoryId, search));
	}

	@GetMapping("/api/vehicles/{id}")
	@PreAuthorize("hasAuthority('vehicle.view')")
	DataResponse<Vehicles.Vehicle> show(@PathVariable long id) {
		return DataResponse.of(vehicles.get(id));
	}

	@PostMapping("/api/vehicles")
	@PreAuthorize("hasAuthority('vehicle.manage')")
	ResponseEntity<DataResponse<Vehicles.Vehicle>> store(@Valid @RequestBody VehicleRequest request) {
		return DataResponse.created(vehicles.create(request));
	}

	@PutMapping("/api/vehicles/{id}")
	@PreAuthorize("hasAuthority('vehicle.manage')")
	DataResponse<Vehicles.Vehicle> update(@PathVariable long id, @Valid @RequestBody VehicleRequest request) {
		return DataResponse.of(vehicles.update(id, request));
	}

	@DeleteMapping("/api/vehicles/{id}")
	@PreAuthorize("hasAuthority('vehicle.manage')")
	Map<String, String> destroy(@PathVariable long id) {
		vehicles.delete(id);
		return Map.of("message", "Araç silindi.");
	}

	/** Kabine yapistirilacak kod. */
	@GetMapping("/api/vehicles/{id}/qr")
	@PreAuthorize("hasAuthority('vehicle.manage')")
	DataResponse<Vehicles.Qr> qr(@PathVariable long id) {
		return DataResponse.of(vehicles.qr(id));
	}

	/** Yeni kod; eski etiket gecersiz olur. */
	@PostMapping("/api/vehicles/{id}/qr")
	@PreAuthorize("hasAuthority('vehicle.manage')")
	DataResponse<Vehicles.Qr> renewQr(@PathVariable long id) {
		return DataResponse.of(vehicles.renewQr(id));
	}

	@GetMapping("/api/vehicles/{id}/boardings")
	@PreAuthorize("hasAuthority('vehicle.view')")
	ListResponse<VehicleBoardings.Boarding> boardings(@PathVariable long id) {
		return new ListResponse<>(boardings.history(id));
	}

	/** Yonetici araci bosaltir (sofor inmeyi unuttuysa). */
	@PostMapping("/api/vehicles/{id}/release")
	@PreAuthorize("hasAuthority('vehicle.manage')")
	DataResponse<Vehicles.Vehicle> release(@PathVariable long id, @AuthenticationPrincipal CurrentUser user) {
		boardings.release(id, user.id());
		return DataResponse.of(vehicles.get(id));
	}

	/** Soforun su anki araci; aracta degilse {@code data} bos. */
	@GetMapping("/api/me/vehicle")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<VehicleBoardings.Current> myVehicle(@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(boardings.current(user.id()).orElse(null));
	}

	@PostMapping("/api/me/vehicle/board")
	@PreAuthorize("hasAuthority('shipment.drive')")
	DataResponse<VehicleBoardings.Current> board(@RequestBody BoardRequest request,
		@AuthenticationPrincipal CurrentUser user) {
		return DataResponse.of(boardings.board(user.id(), request.code()));
	}

	@PostMapping("/api/me/vehicle/leave")
	@PreAuthorize("hasAuthority('shipment.drive')")
	Map<String, String> leave(@AuthenticationPrincipal CurrentUser user) {
		boardings.leave(user.id());
		return Map.of("message", "Araçtan indiniz.");
	}

}
