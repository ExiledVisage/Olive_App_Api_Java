package com.olivamore.api.company;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.identity.Permissions;
import com.olivamore.api.shared.error.ValidationFailedException;
import com.olivamore.api.shared.json.IsoDateTimeDeserializer;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.web.DataResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Genel sayfasi (docs/COMPANY_OVERVIEW.md): sirketin bugunu, butun fabrikalar. */
@RestController
class CompanyTodayController {

	private final Permissions permissions;
	private final CompanyToday today;

	CompanyTodayController(Permissions permissions, CompanyToday today) {
		this.permissions = permissions;
		this.today = today;
	}

	/** {@code ?date=} (verilmezse bugun). Her bolum kendi gorme iznine bakar. */
	@GetMapping("/api/company/today")
	@PreAuthorize("hasAuthority('company.overview')")
	DataResponse<CompanyTodayResponse> show(@RequestParam(required = false) String date,
		@AuthenticationPrincipal CurrentUser user) {
		LocalDate day = date == null ? Timestamps.now().toLocalDate() : parse(date);
		CompanyToday.Sections can = new CompanyToday.Sections(permissions.can(user, "production_batch.view"),
			permissions.can(user, "batch_process.view"), permissions.can(user, "finished_product_run.view"),
			permissions.can(user, "order.view"), permissions.can(user, "shipment.view"),
			permissions.can(user, "attendance.view"), permissions.can(user, "leave.manage"));
		String company = TenantContext.company().map(TenantContext.Company::name).orElse(null);
		return DataResponse.of(today.today(day, company, can));
	}

	private static LocalDate parse(String date) {
		return IsoDateTimeDeserializer.parse(date).map(LocalDateTime::toLocalDate)
			.orElseThrow(() -> ValidationFailedException.of("date", MessageKeys.DATE));
	}

}
