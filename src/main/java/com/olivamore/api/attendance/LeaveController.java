package com.olivamore.api.attendance;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.ListResponse;
import org.springframework.format.annotation.DateTimeFormat;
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

import java.time.LocalDate;

/** Izinler (docs/ATTENDANCE.md): kendi izinlerim yetkisiz, onay ve haklar {@code leave.manage}. */
@RestController
class LeaveController {

	private final Leaves leaves;

	LeaveController(Leaves leaves) {
		this.leaves = leaves;
	}

	/** Yillik hak, kullanilan, kalan ve talepler. */
	@GetMapping("/api/leave/me")
	DataResponse<Leaves.Summary> mine(@AuthenticationPrincipal CurrentUser user,
		@RequestParam(name = "year", required = false) Integer year) {
		return DataResponse.of(leaves.mine(user.id(), year));
	}

	@PostMapping("/api/leave/me/requests")
	ResponseEntity<DataResponse<Leaves.Request>> create(@AuthenticationPrincipal CurrentUser user,
		@RequestBody Leaves.CreateRequest request) {
		return DataResponse.created(leaves.create(user.id(), request));
	}

	@PostMapping("/api/leave/me/requests/{id}/cancel")
	DataResponse<Leaves.Request> cancel(@AuthenticationPrincipal CurrentUser user, @PathVariable long id) {
		return DataResponse.of(leaves.cancel(user.id(), id));
	}

	/** Talep sayisi tahmini: secilen araliktaki is gunleri (talep formu). */
	@GetMapping("/api/leave/me/workdays")
	DataResponse<Integer> workdays(@AuthenticationPrincipal CurrentUser user,
		@RequestParam("from") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
		@RequestParam("to") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return DataResponse.of(to.isBefore(from) ? 0 : leaves.workdays(user.id(), from, to));
	}

	@GetMapping("/api/leave/requests")
	@PreAuthorize("hasAuthority('leave.manage')")
	ListResponse<Leaves.Request> list(@RequestParam(name = "status", required = false) String status,
		@RequestParam(name = "year", required = false) Integer year,
		@RequestParam(name = "user_id", required = false) Long userId) {
		return new ListResponse<>(leaves.list(status, year, userId));
	}

	@PostMapping("/api/leave/requests/{id}/approve")
	@PreAuthorize("hasAuthority('leave.manage')")
	DataResponse<Leaves.Request> approve(@PathVariable long id, @AuthenticationPrincipal CurrentUser user,
		@RequestBody(required = false) Leaves.DecisionRequest decision) {
		return DataResponse.of(leaves.decide(id, true, user.id(), decision));
	}

	@PostMapping("/api/leave/requests/{id}/reject")
	@PreAuthorize("hasAuthority('leave.manage')")
	DataResponse<Leaves.Request> reject(@PathVariable long id, @AuthenticationPrincipal CurrentUser user,
		@RequestBody(required = false) Leaves.DecisionRequest decision) {
		return DataResponse.of(leaves.decide(id, false, user.id(), decision));
	}

	/** Herkesin o yilki izin hakki, kullanilan, bekleyen ve kalan. */
	@GetMapping("/api/leave/balances")
	@PreAuthorize("hasAuthority('leave.manage')")
	ListResponse<Leaves.Balance> balances(@RequestParam("year") int year) {
		return new ListResponse<>(leaves.balances(year));
	}

	@PutMapping("/api/leave/allowances")
	@PreAuthorize("hasAuthority('leave.manage')")
	DataResponse<Leaves.Balance> setAllowance(@RequestBody Leaves.AllowanceRequest request) {
		return DataResponse.of(leaves.setAllowance(request));
	}

}
