package com.olivamore.api.attendance;

import com.olivamore.api.factory.FactoryMembers;
import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.error.ValidationFailedException;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Calisma plani (docs/ATTENDANCE.md), fabrika basina. Kisinin duzeni ({@link #FIXED}, {@link #FLEXIBLE},
 * {@link #VISIT}):
 * <ul>
 * <li>sabit saatli: haftalik satirlar; fabrika geneli ({@code user_id} bos) ya da kisiye ozel (kendi satirlari
 * varsa plani yalniz onlardan olusur, satiri olmayan gun izin)</li>
 * <li>esnek: giris saati yok, haftalik hedef sure ({@code work_plans})</li>
 * <li>ziyaret (danisman): ayda beklenen ziyaret sayisi ({@code work_plans})</li>
 * </ul>
 * Iki fabrikada calisan kisinin her fabrikada ayri plani olur (ornek: Pzt-Car bir fabrikada 08-17, Per-Cum
 * otekinde 09-18).
 */
@Service
class WorkSchedules {

	/** @param weekday 1 Pazartesi ... 7 Pazar */
	record Day(int weekday, LocalTime startsAt, LocalTime endsAt, int breakMinutes) {

		/** Mola dusulmus planli sure. */
		long plannedMinutes() {
			return Math.max(0, Duration.between(startsAt, endsAt).toMinutes() - breakMinutes);
		}

	}

	static final String FIXED = "fixed";
	static final String FLEXIBLE = "flexible";
	static final String VISIT = "visit";
	private static final Set<String> KINDS = Set.of(FIXED, FLEXIBLE, VISIT);
	private static final int MAX_WEEKLY_MINUTES = 7 * 24 * 60;
	private static final int MAX_MONTHLY_VISITS = 31;

	/**
	 * Kisinin bu fabrikadaki duzeni; sabit saatlide hedef ve ziyaret bos.
	 *
	 * @param weeklyTargetMinutes esnek: haftalik hedef
	 * @param monthlyVisits       ziyaret: ayda beklenen ziyaret
	 */
	record Arrangement(String kind, Integer weeklyTargetMinutes, Integer monthlyVisits) {

		static final Arrangement DEFAULT = new Arrangement(FIXED, null, null);

	}

	/**
	 * @param kind     kisinin duzeni (fabrika geneli planda sabit)
	 * @param personal kisiye ozel sabit plan; yoksa null (fabrika geneli gecerli)
	 */
	record Plan(Long userId, String kind, Integer weeklyTargetMinutes, Integer monthlyVisits, List<Day> factory,
		List<Day> personal) {
	}

	record DayRequest(Integer weekday, String startsAt, String endsAt, Integer breakMinutes) {
	}

	/**
	 * @param userId bos ise fabrika geneli plan degisir (yalniz sabit)
	 * @param kind   bos ise sabit; esnek ve ziyarette {@code days} yok sayilir
	 */
	record PlanRequest(Long userId, String kind, Integer weeklyTargetMinutes, Integer monthlyVisits,
		List<DayRequest> days) {
	}

	private record ScheduleLine(Long userId, int weekday, LocalTime startsAt, LocalTime endsAt, int breakMinutes) {
	}

	private record ArrangementLine(long userId, String kind, Integer weeklyTargetMinutes, Integer monthlyVisits) {
	}

	private final JdbcClient jdbc;
	private final FactoryMembers members;

	WorkSchedules(JdbcClient jdbc, FactoryMembers members) {
		this.jdbc = jdbc;
		this.members = members;
	}

	@Transactional(readOnly = true)
	Plan plan(Long userId) {
		List<Day> factory = days(null);
		List<Day> personal = userId == null ? null : days(userId);
		Arrangement arrangement = userId == null ? Arrangement.DEFAULT
			: arrangements(List.of(userId)).getOrDefault(userId, Arrangement.DEFAULT);
		return new Plan(userId, arrangement.kind(), arrangement.weeklyTargetMinutes(), arrangement.monthlyVisits(),
			factory, personal == null || personal.isEmpty() ? null : personal);
	}

	/**
	 * Verilen kapsamin (fabrika ya da kisi) planini tamamen degistirir. Kisi esnek ya da ziyarete gecerse kisiye ozel
	 * saatleri silinir; sabite donerse duzen satiri silinir.
	 */
	@Transactional
	Plan replace(PlanRequest request) {
		String kind = request.kind() == null || request.kind().isBlank() ? FIXED : request.kind().strip();
		ValidationErrors errors = new ValidationErrors();
		if (!KINDS.contains(kind) || request.userId() == null && !FIXED.equals(kind)) {
			errors.add("kind", MessageKeys.IN);
			errors.throwIfAny();
		}
		if (request.userId() != null) {
			requireUser(request.userId());
		}
		if (!FIXED.equals(kind)) {
			Arrangement arrangement = arrangement(kind, request, errors);
			errors.throwIfAny();
			delete(request.userId());
			saveArrangement(request.userId(), arrangement);
			return plan(request.userId());
		}
		List<DayRequest> days = request.days() == null ? List.of() : request.days();
		List<Day> parsed = validate(days);
		delete(request.userId());
		if (request.userId() != null) {
			deleteArrangement(request.userId());
		}
		LocalDateTime now = Timestamps.now();
		for (Day day : parsed) {
			jdbc.sql("""
				insert into work_schedules (user_id, weekday, starts_at, ends_at, break_minutes, created_at, updated_at)
				values (:user, :weekday, :starts, :ends, :break, :now, :now)
				""").param("user", request.userId()).param("weekday", day.weekday()).param("starts", day.startsAt())
				.param("ends", day.endsAt()).param("break", day.breakMinutes()).param("now", now).update();
		}
		return plan(request.userId());
	}

	/** Kisiye ozel plani ve duzeni kaldirir; kisi fabrika genelindeki sabit plana doner. */
	@Transactional
	Plan clearPersonal(long userId) {
		requireUser(userId);
		delete(userId);
		deleteArrangement(userId);
		return plan(userId);
	}

	/** Kisilerin duzenleri; satiri olmayan sabit saatli. */
	@Transactional(readOnly = true)
	Map<Long, Arrangement> arrangements(Collection<Long> userIds) {
		Map<Long, Arrangement> result = new HashMap<>();
		jdbc.sql("""
			select user_id, kind, weekly_target_minutes, monthly_visits from work_plans where user_id in (:users)
			""").param("users", userIds.isEmpty() ? List.of(-1L) : userIds).query(ArrangementLine.class).list()
			.forEach(row -> result.put(row.userId(),
				new Arrangement(row.kind(), row.weeklyTargetMinutes(), row.monthlyVisits())));
		for (Long id : userIds) {
			result.putIfAbsent(id, Arrangement.DEFAULT);
		}
		return result;
	}

	private static Arrangement arrangement(String kind, PlanRequest request, ValidationErrors errors) {
		if (FLEXIBLE.equals(kind)) {
			Integer target = request.weeklyTargetMinutes();
			if (target == null) {
				errors.add("weekly_target_minutes", MessageKeys.REQUIRED);
			} else if (target < 1 || target > MAX_WEEKLY_MINUTES) {
				errors.add("weekly_target_minutes", "Haftalık hedef 1 dakika ile 168 saat arasında olmalıdır.");
			}
			return new Arrangement(kind, target, null);
		}
		Integer visits = request.monthlyVisits();
		if (visits == null) {
			errors.add("monthly_visits", MessageKeys.REQUIRED);
		} else if (visits < 1 || visits > MAX_MONTHLY_VISITS) {
			errors.add("monthly_visits", "Aylık ziyaret 1 ile 31 arasında olmalıdır.");
		}
		return new Arrangement(kind, null, visits);
	}

	private void saveArrangement(long userId, Arrangement arrangement) {
		LocalDateTime now = Timestamps.now();
		jdbc.sql("""
			insert into work_plans (user_id, kind, weekly_target_minutes, monthly_visits, created_at, updated_at)
			values (:user, :kind, :target, :visits, :now, :now)
			on conflict (factory_id, user_id) do update set kind = excluded.kind,
				weekly_target_minutes = excluded.weekly_target_minutes, monthly_visits = excluded.monthly_visits,
				updated_at = excluded.updated_at
			""").param("user", userId).param("kind", arrangement.kind())
			.param("target", arrangement.weeklyTargetMinutes()).param("visits", arrangement.monthlyVisits())
			.param("now", now).update();
	}

	private void deleteArrangement(long userId) {
		jdbc.sql("delete from work_plans where user_id = :user").param("user", userId).update();
	}

	/** Kisilerin gecerli planlari (gun -> plan) toplu: rapor icin. */
	@Transactional(readOnly = true)
	Map<Long, Map<Integer, Day>> effective(Collection<Long> userIds) {
		List<ScheduleLine> rows = jdbc.sql("""
			select user_id, weekday, starts_at, ends_at, break_minutes from work_schedules
			where user_id is null or user_id in (:users)
			""").param("users", userIds.isEmpty() ? List.of(-1L) : userIds).query(ScheduleLine.class).list();
		Map<Integer, Day> factory = new HashMap<>();
		Map<Long, Map<Integer, Day>> personal = new HashMap<>();
		for (ScheduleLine row : rows) {
			Day day = new Day(row.weekday(), row.startsAt(), row.endsAt(), row.breakMinutes());
			if (row.userId() == null) {
				factory.put(row.weekday(), day);
			} else {
				personal.computeIfAbsent(row.userId(), id -> new HashMap<>()).put(row.weekday(), day);
			}
		}
		Map<Long, Map<Integer, Day>> result = new HashMap<>();
		for (Long id : userIds) {
			result.put(id, personal.getOrDefault(id, factory));
		}
		return result;
	}

	/** Kisinin o gunku plani; izin gunuyse null. */
	Day dayOf(Map<Integer, Day> plan, LocalDate date) {
		return plan.get(date.getDayOfWeek().getValue());
	}

	private List<Day> days(Long userId) {
		return jdbc.sql("""
			select user_id, weekday, starts_at, ends_at, break_minutes from work_schedules
			where user_id is not distinct from :user order by weekday
			""").param("user", userId).query(ScheduleLine.class).list().stream()
			.map(r -> new Day(r.weekday(), r.startsAt(), r.endsAt(), r.breakMinutes())).toList();
	}

	private void delete(Long userId) {
		jdbc.sql("delete from work_schedules where user_id is not distinct from :user").param("user", userId)
			.update();
	}

	/** Kisi bu sirketin ve (fabrika seciliyse) bu fabrikanin calisani olmali. */
	private void requireUser(long userId) {
		String name = jdbc.sql("select name from users where id = :id").param("id", userId).query(String.class)
			.optional().orElseThrow(() -> new ModelNotFoundException("User", userId));
		TenantContext.factoryId().filter(factory -> !members.worksAt(userId, factory)).ifPresent(factory -> {
			throw new BusinessRuleException(Attendance.NOT_HERE.formatted(name));
		});
	}

	private List<Day> validate(List<DayRequest> days) {
		ValidationErrors errors = new ValidationErrors();
		List<Day> parsed = new ArrayList<>();
		Set<Integer> seen = new HashSet<>();
		for (int i = 0; i < days.size(); i++) {
			DayRequest day = days.get(i);
			String path = "days." + i + ".";
			if (day.weekday() == null || day.weekday() < 1 || day.weekday() > 7) {
				errors.add(path + "weekday", MessageKeys.IN);
				continue;
			}
			if (!seen.add(day.weekday())) {
				errors.add(path + "weekday", MessageKeys.DISTINCT);
				continue;
			}
			LocalTime starts = time(day.startsAt());
			LocalTime ends = time(day.endsAt());
			if (starts == null) {
				errors.add(path + "starts_at", MessageKeys.REQUIRED);
			}
			if (ends == null) {
				errors.add(path + "ends_at", MessageKeys.REQUIRED);
			}
			if (starts == null || ends == null) {
				continue;
			}
			if (!ends.isAfter(starts)) {
				errors.add(path + "ends_at", "Bitiş saati başlangıçtan sonra olmalıdır.");
				continue;
			}
			int breakMinutes = day.breakMinutes() == null ? 0 : day.breakMinutes();
			if (breakMinutes < 0 || breakMinutes >= Duration.between(starts, ends).toMinutes()) {
				errors.add(path + "break_minutes", "Mola süresi çalışma süresinden kısa olmalıdır.");
				continue;
			}
			parsed.add(new Day(day.weekday(), starts, ends, breakMinutes));
		}
		errors.throwIfAny();
		return parsed;
	}

	private static LocalTime time(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			return LocalTime.parse(value.trim());
		} catch (DateTimeParseException e) {
			throw ValidationFailedException.of("days", MessageKeys.DATE_FORMAT, "format", "HH:mm");
		}
	}

}
