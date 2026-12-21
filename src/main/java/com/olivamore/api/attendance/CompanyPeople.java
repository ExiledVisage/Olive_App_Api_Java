package com.olivamore.api.attendance;

import com.olivamore.api.shared.tenant.CompanyWideReads;
import com.olivamore.api.shared.time.Timestamps;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sirket geneli Kisiler (docs/COMPANY_OVERVIEW.md 4): herkesin su anki hali, fabrika fabrika sayilar ve gun gun
 * mesai saati. Durum kurali: iceride (son gecerli kaydi giris ve yeni) > izinli (onayli izin bugunu kapsiyor) > cikti
 * (bugun girdi, cikti) > gelmedi (bugunku plani basladi, giris yok) > bekleniyor (plani daha baslamadi) > plan yok.
 */
@Service
class CompanyPeople {

	/** Durumlar, siralama icin. */
	static final List<String> STATES = List.of("in", "leave", "out", "absent", "expected", "none");

	/**
	 * @param state     {@link #STATES}
	 * @param factory   iceride ise hangi fabrikada
	 * @param since     iceride: giris; cikti: ilk giris; gelmedi/bekleniyor: planin basi
	 * @param until     cikti: son cikis; izinli: iznin son gunu
	 * @param factories calistigi fabrikalar (bos: butun fabrikalar)
	 */
	record Person(long id, String name, List<String> roles, List<String> factories, String state, String factory,
		LocalDateTime since, LocalDateTime until, LocalDate leaveUntil) {
	}

	/** Fabrikanin kisi sayilari; iceride olmayan kisi calistigi her fabrikada sayilir. */
	record FactoryCounts(long id, String name, Map<String, Integer> counts) {
	}

	record People(String date, Map<String, Integer> counts, List<FactoryCounts> factories, List<Person> people) {
	}

	/** Gunun toplam mesaisi (giris-cikis ciftlerinden, dakika). */
	record Day(String date, long minutes) {
	}

	private record UserRow(long id, String name, String roles, String factoryIds) {
	}

	private record EventRow(long userId, long factoryId, String kind, LocalDateTime occurredAt) {
	}

	private record LeaveRow(long userId, LocalDate endDate) {
	}

	private record ScheduleRow(long factoryId, Long userId, int weekday, LocalTime startsAt) {
	}

	private record Key(long factoryId, long userId) {
	}

	private record Factory(long id, String name) {
	}

	private final JdbcClient jdbc;
	private final CompanyWideReads companyWide;
	private final AttendanceSettings settings;

	CompanyPeople(JdbcClient jdbc, CompanyWideReads companyWide, AttendanceSettings settings) {
		this.jdbc = jdbc;
		this.companyWide = companyWide;
		this.settings = settings;
	}

	@Transactional(readOnly = true)
	People people() {
		return companyWide.read(this::read);
	}

	private People read() {
		LocalDateTime now = Timestamps.now();
		LocalDate today = now.toLocalDate();
		List<Factory> factories = jdbc.sql("select id, name from factories where is_active order by name, id")
			.query(Factory.class).list();
		Map<Long, String> factoryNames = new LinkedHashMap<>();
		factories.forEach(f -> factoryNames.put(f.id(), f.name()));
		List<UserRow> users = jdbc.sql("""
			select u.id, u.name,
				(select string_agg(r.name, ',' order by r.name) from user_roles ur join roles r on r.id = ur.role_id
					where ur.user_id = u.id) as roles,
				(select string_agg(uf.factory_id::text, ',' order by uf.factory_id) from user_factories uf
					where uf.user_id = u.id) as factory_ids
			from users u order by lower(u.name), u.id
			""").query(UserRow.class).list();
		Map<Long, List<EventRow>> events = new HashMap<>();
		jdbc.sql("""
			select user_id, factory_id, kind, occurred_at from attendance_events
			where voided_at is null and occurred_at >= :since order by occurred_at, id
			""").param("since", today.atStartOfDay().minus(settings.forgottenAfter())).query(EventRow.class).list()
			.forEach(e -> events.computeIfAbsent(e.userId(), id -> new ArrayList<>()).add(e));
		Map<Long, LocalDate> leaves = new HashMap<>();
		jdbc.sql("""
			select user_id, max(end_date) as end_date from leave_requests
			where status = 'approved' and :today between start_date and end_date group by user_id
			""").param("today", today).query(LeaveRow.class).list().forEach(l -> leaves.put(l.userId(), l.endDate()));
		Map<Key, LocalTime> starts = starts(today);

		List<Person> people = new ArrayList<>();
		Map<Long, List<Long>> homesOf = new HashMap<>();
		for (UserRow user : users) {
			List<Long> homes = ids(user.factoryIds());
			homesOf.put(user.id(), homes);
			people.add(person(user, homes, events.getOrDefault(user.id(), List.of()), leaves.get(user.id()), starts,
				factoryNames, now));
		}
		people.sort(Comparator.comparingInt((Person p) -> STATES.indexOf(p.state()))
			.thenComparing(Person::name, String.CASE_INSENSITIVE_ORDER));

		Map<String, Integer> counts = zero();
		Map<Long, Map<String, Integer>> byFactory = new LinkedHashMap<>();
		factories.forEach(f -> byFactory.put(f.id(), zero()));
		for (Person person : people) {
			counts.merge(person.state(), 1, Integer::sum);
			if (person.state().equals("in")) {
				long at = events.get(person.id()).getLast().factoryId();
				byFactory.computeIfPresent(at, (k, v) -> bump(v, "in"));
				continue;
			}
			for (long home : homesOf.get(person.id())) {
				byFactory.computeIfPresent(home, (k, v) -> bump(v, person.state()));
			}
		}
		List<FactoryCounts> perFactory = factories.stream()
			.map(f -> new FactoryCounts(f.id(), f.name(), byFactory.get(f.id()))).toList();
		return new People(today.toString(), counts, perFactory, people);
	}

	private Person person(UserRow user, List<Long> homes, List<EventRow> events, LocalDate leaveUntil,
		Map<Key, LocalTime> starts, Map<Long, String> factoryNames, LocalDateTime now) {
		LocalDate today = now.toLocalDate();
		List<String> roles = user.roles() == null ? List.of() : Arrays.asList(user.roles().split(","));
		List<String> factories = homes.stream().map(factoryNames::get).filter(n -> n != null).toList();
		EventRow last = events.isEmpty() ? null : events.getLast();
		if (last != null && last.kind().equals("in")
			&& !last.occurredAt().isBefore(now.minus(settings.forgottenAfter()))) {
			return new Person(user.id(), user.name(), roles, factories, "in", factoryNames.get(last.factoryId()),
				last.occurredAt(), null, null);
		}
		if (leaveUntil != null) {
			return new Person(user.id(), user.name(), roles, factories, "leave", null, null, null, leaveUntil);
		}
		List<EventRow> todays = events.stream().filter(e -> e.occurredAt().toLocalDate().equals(today)).toList();
		LocalDateTime firstIn = todays.stream().filter(e -> e.kind().equals("in")).map(EventRow::occurredAt)
			.findFirst().orElse(null);
		if (firstIn != null) {
			LocalDateTime lastOut = todays.stream().filter(e -> e.kind().equals("out")).map(EventRow::occurredAt)
				.reduce((a, b) -> b).orElse(null);
			return new Person(user.id(), user.name(), roles, factories, "out", null, firstIn, lastOut, null);
		}
		LocalTime start = homes.stream().map(f -> starts.get(new Key(f, user.id()))).filter(t -> t != null)
			.min(Comparator.naturalOrder()).orElse(null);
		if (start == null) {
			return new Person(user.id(), user.name(), roles, factories, "none", null, null, null, null);
		}
		LocalDateTime planned = today.atTime(start);
		return new Person(user.id(), user.name(), roles, factories, now.isAfter(planned) ? "absent" : "expected", null,
			planned, null, null);
	}

	/**
	 * Bugunku plani sabit saatli olanlarin baslangici, fabrika ve kisi basina: kisinin o fabrikada kendi satirlari
	 * varsa yalniz onlar, yoksa fabrikanin geneli; esnek ya da ziyaret plani olanin baslangici yok.
	 */
	private Map<Key, LocalTime> starts(LocalDate today) {
		int weekday = today.getDayOfWeek().getValue();
		List<ScheduleRow> rows = jdbc.sql("select factory_id, user_id, weekday, starts_at from work_schedules")
			.query(ScheduleRow.class).list();
		Set<Key> personal = new HashSet<>();
		Map<Key, LocalTime> own = new HashMap<>();
		Map<Long, LocalTime> general = new HashMap<>();
		for (ScheduleRow row : rows) {
			if (row.userId() != null) {
				personal.add(new Key(row.factoryId(), row.userId()));
				if (row.weekday() == weekday) {
					own.put(new Key(row.factoryId(), row.userId()), row.startsAt());
				}
			} else if (row.weekday() == weekday) {
				general.put(row.factoryId(), row.startsAt());
			}
		}
		Set<Key> other = new HashSet<>(jdbc.sql("select factory_id, user_id from work_plans")
			.query((rs, i) -> new Key(rs.getLong("factory_id"), rs.getLong("user_id"))).list());
		List<Key> members = jdbc.sql("select factory_id, user_id from user_factories")
			.query((rs, i) -> new Key(rs.getLong("factory_id"), rs.getLong("user_id"))).list();
		Map<Key, LocalTime> starts = new HashMap<>();
		for (Key member : members) {
			if (other.contains(member)) {
				continue;
			}
			LocalTime start = personal.contains(member) ? own.get(member) : general.get(member.factoryId());
			if (start != null) {
				starts.put(member, start);
			}
		}
		return starts;
	}

	/** Aralikta gun gun toplam mesai: girisle ardindan gelen cikis (ayni kisi, ayni fabrika). */
	@Transactional(readOnly = true)
	List<Day> hours(LocalDate from, LocalDate to) {
		Map<LocalDate, Long> minutes = new HashMap<>();
		companyWide.read(() -> jdbc.sql("""
			with pairs as (
				select kind, occurred_at,
					lead(kind) over w as next_kind, lead(occurred_at) over w as next_at
				from attendance_events
				where voided_at is null and occurred_at >= :from and occurred_at < :to
				window w as (partition by user_id, factory_id order by occurred_at, id)
			)
			select cast(occurred_at as date) as day,
				cast(sum(extract(epoch from (next_at - occurred_at)) / 60) as bigint) as minutes
			from pairs
			where kind = 'in' and next_kind = 'out' and next_at - occurred_at <= make_interval(mins => :longest)
			group by cast(occurred_at as date)
			""").param("from", from.atStartOfDay()).param("to", to.plusDays(2).atStartOfDay())
			.param("longest", (int) settings.forgottenAfter().toMinutes())
			.query((rs, i) -> Map.entry(rs.getDate("day").toLocalDate(), rs.getLong("minutes"))).list())
			.forEach(e -> minutes.put(e.getKey(), e.getValue()));
		List<Day> days = new ArrayList<>();
		for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
			days.add(new Day(day.toString(), minutes.getOrDefault(day, 0L)));
		}
		return days;
	}

	private static Map<String, Integer> zero() {
		Map<String, Integer> counts = new LinkedHashMap<>();
		STATES.forEach(s -> counts.put(s, 0));
		return counts;
	}

	private static Map<String, Integer> bump(Map<String, Integer> counts, String state) {
		counts.merge(state, 1, Integer::sum);
		return counts;
	}

	private static List<Long> ids(String csv) {
		return csv == null || csv.isBlank() ? List.of() : Arrays.stream(csv.split(",")).map(Long::valueOf).toList();
	}

}
