package com.olivamore.api.attendance;

import com.olivamore.api.shared.error.ValidationFailedException;
import com.olivamore.api.shared.json.IsoDateTimeDeserializer;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.web.DataResponse;
import com.olivamore.api.shared.web.ListResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** Sirket geneli Kisiler sayfasi (docs/COMPANY_OVERVIEW.md 4); mesai gorme izniyle. */
@RestController
class CompanyPeopleController {

	/** Saat grafiginin en uzun araligi. */
	private static final int MAX_DAYS = 62;

	private final CompanyPeople people;

	CompanyPeopleController(CompanyPeople people) {
		this.people = people;
	}

	@GetMapping("/api/company/people")
	@PreAuthorize("hasAuthority('company.overview') and hasAuthority('attendance.view')")
	DataResponse<CompanyPeople.People> people() {
		return DataResponse.of(people.people());
	}

	/** {@code ?from&to} (verilmezse son 7 gun, bugun dahil). */
	@GetMapping("/api/company/people/hours")
	@PreAuthorize("hasAuthority('company.overview') and hasAuthority('attendance.view')")
	ListResponse<CompanyPeople.Day> hours(@RequestParam(required = false) String from,
		@RequestParam(required = false) String to) {
		LocalDate end = to == null ? Timestamps.now().toLocalDate() : parse("to", to);
		LocalDate start = from == null ? end.minusDays(6) : parse("from", from);
		if (start.isAfter(end) || ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) {
			throw ValidationFailedException.of("from", MessageKeys.DATE);
		}
		return new ListResponse<>(people.hours(start, end));
	}

	private static LocalDate parse(String field, String date) {
		return IsoDateTimeDeserializer.parse(date).map(LocalDateTime::toLocalDate)
			.orElseThrow(() -> ValidationFailedException.of(field, MessageKeys.DATE));
	}

}
