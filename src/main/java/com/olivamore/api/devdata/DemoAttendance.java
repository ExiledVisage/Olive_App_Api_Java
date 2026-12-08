package com.olivamore.api.devdata;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Demo sirketinin mesai planlari ve giris-cikislari (docs/ATTENDANCE.md, docs/MULTI_TENANCY.md "Yoklama cok
 * fabrikada"): fabrika basina varsayilan plan, bekcinin vardiyasi, muhendisin esnek ya da iki fabrikaya bolunmus
 * plani, danismanin ziyaretleri. Kayitlar ilk gunden son gune: gec kalma, erken gelme, fazla mesai, okutarak mola,
 * hasat cumartesileri, unutulan cikis ve devamsizlik. Son gun yalniz kesme saatine kadarki girisler (iceridekiler).
 * Izinler: gecmiste onayli yillik ve hastalik izinleri (o gunlerin kayitlari silinir), ileride bekleyen talepler.
 * Tablolarin sahibi olarak, kayitlarin fabrikasi acikca yazilir.
 */
final class DemoAttendance {

	private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
	private static final LocalTime CUTOFF = LocalTime.of(15, 30);
	private static final Set<String> HARVEST_ROLES = Set.of("operator", "production_operator", "warehouse_operator");

	/** Gunun plani: sabit saat, esnek ya da ziyaret. */
	private record Shift(LocalTime starts, LocalTime ends) {
	}

	private record Event(long factory, long user, String kind, LocalDateTime at, Long guard) {
	}

	private final JdbcTemplate jdbc;
	private final DemoCompanies.Profile profile;
	private final DemoStaff staff;
	private final LocalDate firstDay;
	private final LocalDate lastDay;
	private final Random random;
	/** Izinler ayri dizi: giris-cikislarin rastgele sirasi degismez. */
	private final Random leaveRandom;
	private final List<Event> events = new ArrayList<>();

	DemoAttendance(JdbcTemplate jdbc, DemoCompanies.Profile profile, DemoStaff staff, LocalDate firstDay,
		LocalDate lastDay, long seed) {
		this.jdbc = jdbc;
		this.profile = profile;
		this.staff = staff;
		this.firstDay = firstDay;
		this.lastDay = lastDay;
		this.random = new Random(seed);
		this.leaveRandom = new Random(seed * 31 + 7);
	}

	void run() {
		for (int f = 0; f < profile.factories().size(); f++) {
			factory(f);
		}
		Map<Long, Set<LocalDate>> onLeave = leaves();
		events.removeIf(e -> onLeave.getOrDefault(e.user(), Set.of()).contains(e.at().toLocalDate()));
		jdbc.batchUpdate("""
			insert into attendance_events (factory_id, user_id, kind, occurred_at, source, recorded_by_user_id,
				device_label, created_at, updated_at)
			values (?, ?, ?, ?, 'scan', ?, 'Kapı tableti', ?, ?)
			""", events, 500, (ps, e) -> {
			ps.setLong(1, e.factory());
			ps.setLong(2, e.user());
			ps.setString(3, e.kind());
			LocalDateTime utc = e.at().atZone(ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
			ps.setObject(4, utc);
			ps.setObject(5, e.guard());
			ps.setObject(6, utc);
			ps.setObject(7, utc);
		});
	}

	private void factory(int index) {
		long factory = index + 1L;
		DemoCompanies.Site site = profile.factories().get(index);
		Map<DayOfWeek, Shift> defaults = defaults(factory, site);
		String suffix = profile.multiFactory() ? "." + site.key() : "";
		long guard = staff.person("bekci" + suffix).id();

		for (DemoStaff.Person person : staff.people()) {
			String key = person.key();
			if (key.equals("admin")) {
				continue;
			}
			boolean here = person.factories().contains(index);
			Map<DayOfWeek, Shift> plan = defaults;
			if (key.startsWith("bekci") && here) {
				plan = personal(factory, person.id(), days(DayOfWeek.SATURDAY), LocalTime.of(7, 0), 9);
			} else if (key.equals("planner") && profile.multiFactory()) {
				List<DayOfWeek> days = index == 0 ? List.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
					: List.of(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY);
				plan = personal(factory, person.id(), days, start(site), 9);
			} else if (key.equals("muhendis")) {
				if (profile.multiFactory()) {
					List<DayOfWeek> days = index == 0 ? List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY,
						DayOfWeek.WEDNESDAY) : List.of(DayOfWeek.THURSDAY, DayOfWeek.FRIDAY);
					plan = personal(factory, person.id(), days, index == 0 ? LocalTime.of(8, 0) : LocalTime.of(9, 0),
						9);
				} else if (profile.slug().length() % 2 == 0) {
					flexible(factory, person.id(), 2400);
					plan = null;
				} else {
					plan = personal(factory, person.id(), days(null), LocalTime.of(9, 0), 9);
				}
			} else if (key.equals("danisman")) {
				visits(factory, person.id(), 2);
				continue;
			} else if (key.equals("gm")) {
				if (index == 0) {
					flexible(factory, person.id(), 2700);
				}
				continue;
			} else if (!here) {
				continue;
			}
			for (LocalDate day = firstDay; !day.isAfter(lastDay); day = day.plusDays(1)) {
				Shift shift = plan == null ? flexibleDay(day) : plan.get(day.getDayOfWeek());
				if (shift != null) {
					workday(factory, person.id(), guard, day, shift);
				} else if (harvestSaturday(day) && HARVEST_ROLES.contains(person.role()) && random.nextBoolean()) {
					workday(factory, person.id(), guard, day, new Shift(LocalTime.of(8, 0), LocalTime.of(13, 0)));
				}
			}
		}
		for (DemoStaff.Person person : staff.people()) {
			if (person.key().equals("gm") && index == 0) {
				for (LocalDate day = firstDay; !day.isAfter(lastDay); day = day.plusDays(1)) {
					Shift shift = flexibleDay(day);
					if (shift != null) {
						workday(factory, person.id(), guard, day, shift);
					}
				}
			}
			if (person.key().equals("danisman")) {
				visitDays(factory, person.id(), guard);
			}
		}
	}

	/** Fabrika geneli plan: sitenin saati verilmisse Pazartesi-Cuma 9 saat (60 dk mola), yoksa migration'inki. */
	private Map<DayOfWeek, Shift> defaults(long factory, DemoCompanies.Site site) {
		if (site.starts() != null) {
			jdbc.update("delete from work_schedules where factory_id = ? and user_id is null", factory);
			for (DayOfWeek day : days(null)) {
				jdbc.update("""
					insert into work_schedules (factory_id, user_id, weekday, starts_at, ends_at, break_minutes,
						created_at, updated_at)
					values (?, null, ?, ?, ?, 60, ?, ?)
					""", factory, day.getValue(), site.starts(), site.starts().plusHours(9), firstDay.atTime(7, 0),
					firstDay.atTime(7, 0));
			}
		}
		Map<DayOfWeek, Shift> plan = new HashMap<>();
		jdbc.query("select weekday, starts_at, ends_at from work_schedules where factory_id = ? and user_id is null",
			rs -> {
				plan.put(DayOfWeek.of(rs.getInt("weekday")), new Shift(rs.getTime("starts_at").toLocalTime(),
					rs.getTime("ends_at").toLocalTime()));
			}, factory);
		return plan;
	}

	private static LocalTime start(DemoCompanies.Site site) {
		return site.starts() == null ? LocalTime.of(8, 0) : site.starts();
	}

	/** Pazartesi-Cuma, verilirse bir gun daha. */
	private static List<DayOfWeek> days(DayOfWeek extra) {
		List<DayOfWeek> days = new ArrayList<>(List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
			DayOfWeek.THURSDAY, DayOfWeek.FRIDAY));
		if (extra != null) {
			days.add(extra);
		}
		return days;
	}

	private Map<DayOfWeek, Shift> personal(long factory, long user, List<DayOfWeek> days, LocalTime starts,
		int hours) {
		Map<DayOfWeek, Shift> plan = new HashMap<>();
		for (DayOfWeek day : days) {
			jdbc.update("""
				insert into work_schedules (factory_id, user_id, weekday, starts_at, ends_at, break_minutes, created_at,
					updated_at)
				values (?, ?, ?, ?, ?, 60, ?, ?)
				""", factory, user, day.getValue(), starts, starts.plusHours(hours), firstDay.atTime(7, 0),
				firstDay.atTime(7, 0));
			plan.put(day, new Shift(starts, starts.plusHours(hours)));
		}
		return plan;
	}

	private void flexible(long factory, long user, int weeklyMinutes) {
		jdbc.update("""
			insert into work_plans (factory_id, user_id, kind, weekly_target_minutes, created_at, updated_at)
			values (?, ?, 'flexible', ?, ?, ?)
			""", factory, user, weeklyMinutes, firstDay.atTime(7, 0), firstDay.atTime(7, 0));
	}

	private void visits(long factory, long user, int monthly) {
		jdbc.update("""
			insert into work_plans (factory_id, user_id, kind, monthly_visits, created_at, updated_at)
			values (?, ?, 'visit', ?, ?, ?)
			""", factory, user, monthly, firstDay.atTime(7, 0), firstDay.atTime(7, 0));
	}

	/** Esnek: hafta ici, gelis 08-10 arasi, 7-10 saat; ara sira gelmez. */
	private Shift flexibleDay(LocalDate day) {
		if (day.getDayOfWeek().getValue() > 5 || random.nextInt(12) == 0) {
			return null;
		}
		LocalTime starts = LocalTime.of(8, 0).plusMinutes(random.nextInt(120));
		return new Shift(starts, starts.plusMinutes(420 + random.nextInt(180)));
	}

	/** Danisman ayda iki kez, hafta ici bir gun 2-4 saat. */
	private void visitDays(long factory, long user, long guard) {
		Set<LocalDate> visits = new HashSet<>();
		for (LocalDate month = firstDay.withDayOfMonth(1); !month.isAfter(lastDay); month = month.plusMonths(1)) {
			for (int i = 0; i < 2; i++) {
				LocalDate day = month.plusDays(random.nextInt(month.lengthOfMonth()));
				if (day.getDayOfWeek().getValue() <= 5 && !day.isBefore(firstDay) && !day.isAfter(lastDay)) {
					visits.add(day);
				}
			}
		}
		for (LocalDate day : visits.stream().sorted().toList()) {
			LocalTime starts = LocalTime.of(10, 0).plusMinutes(random.nextInt(60));
			add(factory, user, "in", day.atTime(starts), guard);
			add(factory, user, "out", day.atTime(starts.plusMinutes(120 + random.nextInt(120))), guard);
		}
	}

	private static boolean harvestSaturday(LocalDate day) {
		return day.getDayOfWeek() == DayOfWeek.SATURDAY && (day.getMonthValue() >= 10 || day.getMonthValue() <= 1);
	}

	/** Plana gore bir gun: devamsizlik, gec/erken gelme, mola, fazla mesai, unutulan cikis. */
	private void workday(long factory, long user, long guard, LocalDate day, Shift shift) {
		int roll = random.nextInt(100);
		if (roll < 4) {
			return;
		}
		int arrival = roll < 74 ? -10 + random.nextInt(16) : roll < 92 ? 6 + random.nextInt(35)
			: -30 + random.nextInt(16);
		int leave = random.nextInt(100) < 85 ? -5 + random.nextInt(26) : 45 + random.nextInt(106);
		LocalDateTime in = day.atTime(shift.starts()).plusMinutes(arrival);
		LocalDateTime out = day.atTime(shift.ends()).plusMinutes(leave);
		add(factory, user, "in", in, guard);
		if (random.nextInt(100) < 25 && Duration.between(in, out).toMinutes() > 300) {
			LocalDateTime breakOut = day.atTime(12, 0).plusMinutes(random.nextInt(30));
			add(factory, user, "out", breakOut, guard);
			add(factory, user, "in", breakOut.plusMinutes(30 + random.nextInt(31)), guard);
		}
		if (random.nextInt(100) < 3) {
			return;
		}
		add(factory, user, "out", out, guard);
	}

	/** Izin talepleri; onayli izin gunleri kisi kisi (o gunlerin giris-cikislari yazilmaz). */
	private Map<Long, Set<LocalDate>> leaves() {
		Map<Long, Set<LocalDate>> onLeave = new HashMap<>();
		long admin = staff.person("admin").id();
		for (DemoStaff.Person person : staff.people()) {
			String key = person.key();
			if (key.equals("admin") || key.equals("gm") || key.equals("danisman") || key.startsWith("bekci")) {
				continue;
			}
			Set<LocalDate> taken = onLeave.computeIfAbsent(person.id(), id -> new HashSet<>());
			if (leaveRandom.nextInt(100) < 45) {
				leave(person.id(), admin, "annual", "approved", pastWorkday(), 1 + leaveRandom.nextInt(3), taken);
			}
			if (leaveRandom.nextInt(100) < 20) {
				leave(person.id(), admin, "sick", "approved", pastWorkday(), 1 + leaveRandom.nextInt(2), taken);
			}
			if (leaveRandom.nextInt(100) < 25) {
				LocalDate start = workdayFrom(lastDay.plusDays(7 + leaveRandom.nextInt(24)));
				leave(person.id(), admin, "annual", "pending", start, 2 + leaveRandom.nextInt(4), new HashSet<>());
			}
		}
		return onLeave;
	}

	private LocalDate pastWorkday() {
		long span = Math.max(1, Duration.between(firstDay.atStartOfDay(), lastDay.minusDays(7).atStartOfDay())
			.toDays());
		return workdayFrom(firstDay.plusDays(leaveRandom.nextLong(span)));
	}

	private static LocalDate workdayFrom(LocalDate day) {
		LocalDate d = day;
		while (d.getDayOfWeek().getValue() > DayOfWeek.FRIDAY.getValue()) {
			d = d.plusDays(1);
		}
		return d;
	}

	/** @param workdays Pazartesi-Cuma gun sayisi; onayli ise gunleri {@code taken}'a eklenir, cakisan atlanir */
	private void leave(long user, long admin, String kind, String status, LocalDate start, int workdays,
		Set<LocalDate> taken) {
		int count = 0;
		LocalDate end = start;
		for (LocalDate d = start; count < workdays; d = d.plusDays(1)) {
			if (d.getDayOfWeek().getValue() <= DayOfWeek.FRIDAY.getValue()) {
				count++;
			}
			end = d;
		}
		for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
			if (taken.contains(d)) {
				return;
			}
		}
		boolean approved = status.equals("approved");
		LocalDateTime created = start.minusDays(6).atTime(9, 30);
		jdbc.update("""
			insert into leave_requests (user_id, kind, start_date, end_date, days, status, decided_by_user_id,
				decided_at, created_at, updated_at)
			values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
			""", user, kind, start, end, count, status, approved ? admin : null,
			approved ? created.plusDays(1) : null, created, approved ? created.plusDays(1) : created);
		if (approved) {
			for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
				taken.add(d);
			}
		}
	}

	/** Son gun kesme saatinden sonrasi yazilmaz. */
	private void add(long factory, long user, String kind, LocalDateTime at, long guard) {
		LocalDate day = at.toLocalDate();
		if (day.isAfter(lastDay) || day.equals(lastDay) && !at.toLocalTime().isBefore(CUTOFF)) {
			return;
		}
		events.add(new Event(factory, user, kind, at, guard));
	}

}
