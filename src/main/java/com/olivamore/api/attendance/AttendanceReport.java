package com.olivamore.api.attendance;

import com.olivamore.api.shared.error.ValidationFailedException;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Mesai raporu (docs/ATTENDANCE.md): giris-cikislar araliklara eslenir (cikis, girisin tarihine yazilir; gece
 * vardiyasi da tek gun), gunluk calisilan sure plana gore fazla mesai, eksik ve gec kalma olur.
 * <ul>
 * <li>calisilan = iceride gecen sure - (atanan mola - okutarak verilen mola, sifirdan kucukse sifir)</li>
 * <li>fazla mesai = calisilan - planli (erken gelme dahil her dakika), yuvarlama diliminde asagi; plansiz gunde
 * calisilanin tamami</li>
 * <li>cikisi olmayan giris: bugun ise "iceride" (su ana kadar sayilir), gecmis gunse "cikis yok" (sayilmaz)</li>
 * </ul>
 * Kisinin duzenine gore ({@link WorkSchedules}): sabit saatlide yukaridaki gibi gun gun. Esnekte gun gun plan, gec
 * kalma, devamsizlik ve eksik yok; hafta hafta (Pazartesi-Pazar, araliga dusen gunler oraninda) hedefi asan fazla
 * mesai, biten haftada eksik. Ziyarette yalniz ziyaret gunleri ve sureleri, ay ay beklenen ziyaret sayisi.
 * Rapor istegin fabrikasinin kayitlari ve planlariyla. Onayli izin gunu ({@link Leaves}) planli sayilmaz: devamsiz ve
 * eksik olmaz, gunde izin turu yazilir.
 */
@Service
class AttendanceReport {

	record Day(LocalDate date, LocalDateTime firstIn, LocalDateTime lastOut, long presentMinutes,
		long breakMinutes, long workedMinutes, long plannedMinutes, long overtimeMinutes, long missingMinutes,
		long lateMinutes, boolean missingCheckout, boolean absent, boolean inside, String leave) {
	}

	/** @param expectedVisits ziyarette araliga dusen beklenen ziyaret; obur duzenlerde bos */
	record Totals(long workedMinutes, long plannedMinutes, long overtimeMinutes, long missingMinutes,
		int workedDays, int absentDays, int missingCheckouts, Integer expectedVisits, int leaveDays) {
	}

	/** Esnek duzende hafta (araliga dusen kismi); hedef gun orani kadar. */
	record Week(LocalDate from, LocalDate to, long targetMinutes, long workedMinutes, long overtimeMinutes,
		long missingMinutes, boolean finished) {
	}

	/**
	 * @param kind  sabit, esnek ya da ziyaret ({@link WorkSchedules})
	 * @param weeks yalniz esnek duzende
	 */
	record UserReport(Attendance.User user, String kind, Integer weeklyTargetMinutes, Integer monthlyVisits,
		Totals totals, List<Day> days, List<Week> weeks) {
	}

	record Report(LocalDate from, LocalDate to, int roundingMinutes, List<UserReport> users) {
	}

	private record EventLine(long userId, String userName, String kind, LocalDateTime occurredAt) {
	}

	private record Interval(LocalDateTime in, LocalDateTime out, boolean open) {
	}

	private final JdbcClient jdbc;
	private final WorkSchedules schedules;
	private final AttendanceSettings settings;
	private final Leaves leaves;

	AttendanceReport(JdbcClient jdbc, WorkSchedules schedules, AttendanceSettings settings, Leaves leaves) {
		this.jdbc = jdbc;
		this.schedules = schedules;
		this.settings = settings;
		this.leaves = leaves;
	}

	/**
	 * @param userId bos ise araligin herhangi bir gununde kaydi olan herkes
	 */
	@Transactional(readOnly = true)
	Report report(LocalDate from, LocalDate to, Long userId) {
		if (from == null || to == null) {
			throw ValidationFailedException.of(from == null ? "from" : "to", MessageKeys.REQUIRED);
		}
		if (to.isBefore(from)) {
			throw ValidationFailedException.of("to", "Bitiş tarihi başlangıçtan önce olamaz.");
		}
		if (from.plusDays(92).isBefore(to)) {
			throw ValidationFailedException.of("to", "Rapor en fazla 3 aylık olabilir.");
		}
		// Gece vardiyasinin cikisi ertesi gune duser; araligin bir gun sonrasina kadar okunur.
		List<EventLine> rows = jdbc.sql("""
			select e.user_id, u.name as user_name, e.kind, e.occurred_at
			from attendance_events e join users u on u.id = e.user_id
			where e.voided_at is null and (cast(:user as bigint) is null or e.user_id = :user)
				and e.occurred_at >= :from and e.occurred_at < :to
			order by e.user_id, e.occurred_at, e.id
			""").param("user", userId).param("from", settings.dayStartUtc(from))
			.param("to", settings.dayStartUtc(to.plusDays(2))).query(EventLine.class).list();

		Map<Long, Attendance.User> users = new LinkedHashMap<>();
		Map<Long, List<EventLine>> byUser = new LinkedHashMap<>();
		for (EventLine row : rows) {
			users.putIfAbsent(row.userId(), new Attendance.User(row.userId(), row.userName()));
			byUser.computeIfAbsent(row.userId(), id -> new ArrayList<>()).add(row);
		}
		if (userId != null && !users.containsKey(userId)) {
			jdbc.sql("select id, name from users where id = :id").param("id", userId).query(Attendance.User.class)
				.optional().ifPresent(u -> users.put(u.id(), u));
		}
		Map<Long, Map<Integer, WorkSchedules.Day>> plans = schedules.effective(users.keySet());
		Map<Long, WorkSchedules.Arrangement> arrangements = schedules.arrangements(users.keySet());
		Map<Long, Map<LocalDate, String>> leaveDays = leaves.approvedDays(users.keySet(), from, to);
		LocalDate today = settings.local(Timestamps.now()).toLocalDate();

		List<UserReport> result = new ArrayList<>();
		for (Attendance.User user : users.values()) {
			WorkSchedules.Arrangement arrangement = arrangements.get(user.id());
			boolean fixed = WorkSchedules.FIXED.equals(arrangement.kind());
			List<Day> days = days(byUser.getOrDefault(user.id(), List.of()), fixed ? plans.get(user.id()) : null,
				fixed, from, to, leaveDays.getOrDefault(user.id(), Map.of()));
			List<Week> weeks = WorkSchedules.FLEXIBLE.equals(arrangement.kind())
				? weeks(days, arrangement.weeklyTargetMinutes(), today) : List.of();
			Integer expected = WorkSchedules.VISIT.equals(arrangement.kind())
				? expectedVisits(arrangement.monthlyVisits(), from, to) : null;
			result.add(new UserReport(user, arrangement.kind(), arrangement.weeklyTargetMinutes(),
				arrangement.monthlyVisits(), totals(days, weeks, expected), days, weeks));
		}
		result.sort((a, b) -> a.user().name().compareToIgnoreCase(b.user().name()));
		return new Report(from, to, settings.roundingMinutes(), result);
	}

	/** @param fixed sabit saatli; degilse gunluk plan, fazla mesai, gec kalma ve devamsizlik yok */
	private List<Day> days(List<EventLine> rows, Map<Integer, WorkSchedules.Day> plan, boolean fixed, LocalDate from,
		LocalDate to, Map<LocalDate, String> leaveDays) {
		LocalDateTime now = Timestamps.now();
		LocalDate today = settings.local(now).toLocalDate();
		Map<LocalDate, List<Interval>> byDay = new TreeMap<>();
		LocalDateTime openIn = null;
		for (EventLine row : rows) {
			if ("in".equals(row.kind())) {
				if (openIn != null) {
					add(byDay, new Interval(openIn, null, false));
				}
				openIn = row.occurredAt();
			} else if (openIn != null) {
				if (Duration.between(openIn, row.occurredAt()).compareTo(settings.forgottenAfter()) > 0) {
					add(byDay, new Interval(openIn, null, false));
				} else {
					add(byDay, new Interval(openIn, row.occurredAt(), false));
				}
				openIn = null;
			}
		}
		if (openIn != null) {
			boolean ongoing = !openIn.isBefore(now.minus(settings.forgottenAfter()));
			add(byDay, new Interval(openIn, ongoing ? now : null, ongoing));
		}

		List<Day> days = new ArrayList<>();
		for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
			String leave = leaveDays.get(date);
			WorkSchedules.Day planned = plan == null || leave != null ? null : schedules.dayOf(plan, date);
			days.add(day(date, byDay.getOrDefault(date, List.of()), planned, fixed, date.isBefore(today), leave));
		}
		return days;
	}

	private void add(Map<LocalDate, List<Interval>> byDay, Interval interval) {
		byDay.computeIfAbsent(settings.local(interval.in()).toLocalDate(), d -> new ArrayList<>()).add(interval);
	}

	/** @param leave onayli izin turu; izin gununde plan yok (devamsiz, eksik, gec yok) */
	private Day day(LocalDate date, List<Interval> intervals, WorkSchedules.Day plan, boolean fixed, boolean past,
		String leave) {
		long planned = plan == null ? 0 : plan.plannedMinutes();
		if (intervals.isEmpty()) {
			boolean absent = past && planned > 0;
			return new Day(date, null, null, 0, 0, 0, planned, 0, absent ? planned : 0, 0, false, absent, false,
				leave);
		}
		long present = 0;
		long gaps = 0;
		LocalDateTime previousOut = null;
		boolean missingCheckout = false;
		boolean inside = false;
		LocalDateTime lastOut = null;
		for (Interval interval : intervals) {
			if (interval.out() == null) {
				missingCheckout = true;
				previousOut = null;
				continue;
			}
			if (previousOut != null && interval.in().isAfter(previousOut)) {
				gaps += Duration.between(previousOut, interval.in()).toMinutes();
			}
			present += Duration.between(interval.in(), interval.out()).toMinutes();
			previousOut = interval.out();
			if (interval.open()) {
				inside = true;
			} else {
				lastOut = interval.out();
			}
		}
		long assignedBreak = plan == null ? 0 : plan.breakMinutes();
		long deducted = Math.min(present, Math.max(0, assignedBreak - gaps));
		long worked = present - deducted;
		long overtime = fixed ? round(Math.max(0, worked - planned)) : 0;
		boolean finished = past && !inside;
		long missing = finished && planned > 0 ? Math.max(0, planned - worked) : 0;
		LocalDateTime firstIn = intervals.getFirst().in();
		long late = plan == null ? 0
			: Math.max(0, Duration.between(date.atTime(plan.startsAt()), settings.local(firstIn)).toMinutes());
		return new Day(date, firstIn, lastOut, present, gaps + deducted, worked, planned, overtime, missing, late,
			missingCheckout, false, inside, leave);
	}

	/** Pazartesi-Pazar haftalar, araliga dusen gunlerle; hedef gun orani kadar. */
	private List<Week> weeks(List<Day> days, int weeklyTarget, LocalDate today) {
		List<Week> weeks = new ArrayList<>();
		int i = 0;
		while (i < days.size()) {
			LocalDate start = days.get(i).date();
			long worked = 0;
			int count = 0;
			LocalDate end = start;
			do {
				worked += days.get(i).workedMinutes();
				end = days.get(i).date();
				// Izin gunu hedeften duser
				count += days.get(i).leave() == null ? 1 : 0;
				i++;
			} while (i < days.size() && days.get(i).date().getDayOfWeek() != DayOfWeek.MONDAY);
			long target = (long) weeklyTarget * count / 7;
			boolean finished = end.isBefore(today);
			weeks.add(new Week(start, end, target, worked, round(Math.max(0, worked - target)),
				finished ? Math.max(0, target - worked) : 0, finished));
		}
		return weeks;
	}

	/** Ay ay, araliga dusen gun orani kadar; toplam yuvarlanir. */
	private static int expectedVisits(int monthlyVisits, LocalDate from, LocalDate to) {
		double expected = 0;
		for (LocalDate month = from.withDayOfMonth(1); !month.isAfter(to); month = month.plusMonths(1)) {
			LocalDate first = month.isBefore(from) ? from : month;
			LocalDate monthEnd = month.plusMonths(1).minusDays(1);
			LocalDate last = monthEnd.isAfter(to) ? to : monthEnd;
			expected += (double) monthlyVisits * (ChronoUnit.DAYS.between(first, last) + 1) / month.lengthOfMonth();
		}
		return (int) Math.round(expected);
	}

	private long round(long minutes) {
		int step = settings.roundingMinutes();
		return step <= 0 ? minutes : minutes / step * step;
	}

	/** Esnekte plan, fazla mesai ve eksik haftalardan. */
	private static Totals totals(List<Day> days, List<Week> weeks, Integer expectedVisits) {
		long worked = 0;
		long planned = 0;
		long overtime = 0;
		long missing = 0;
		int workedDays = 0;
		int absent = 0;
		int missingCheckouts = 0;
		int leaveDays = 0;
		for (Day day : days) {
			leaveDays += day.leave() == null ? 0 : 1;
			worked += day.workedMinutes();
			planned += day.plannedMinutes();
			overtime += day.overtimeMinutes();
			missing += day.missingMinutes();
			workedDays += day.firstIn() == null ? 0 : 1;
			absent += day.absent() ? 1 : 0;
			missingCheckouts += day.missingCheckout() ? 1 : 0;
		}
		if (!weeks.isEmpty()) {
			planned = weeks.stream().mapToLong(Week::targetMinutes).sum();
			overtime = weeks.stream().mapToLong(Week::overtimeMinutes).sum();
			missing = weeks.stream().mapToLong(Week::missingMinutes).sum();
		}
		return new Totals(worked, planned, overtime, missing, workedDays, absent, missingCheckouts, expectedVisits,
			leaveDays);
	}

}
