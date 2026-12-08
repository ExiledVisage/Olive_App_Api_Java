package com.olivamore.api.attendance;

import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Izinler (docs/ATTENDANCE.md): isci talep eder, {@code leave.manage} yetkilisi onaylar ya da reddeder. Yillik
 * izin hakki yil yil ({@code leave_allowances}, yoksa {@code olive.attendance.annual-leave-days}); kullanilan, onayli
 * yillik izinlerin is gunleri (izin baslangicinin yilina yazilir). Is gunu kisinin bu fabrikadaki sabit planinin
 * calisma gunleri; plani yoksa ya da esnek/ziyaretse Pazartesi-Cuma. Onayli izin gunu mesai raporunda devamsiz
 * sayilmaz ({@link AttendanceReport}).
 */
@Service
class Leaves {

	static final String ANNUAL = "annual";
	static final Set<String> KINDS = Set.of(ANNUAL, "sick", "excuse", "unpaid");
	static final String PENDING = "pending";
	static final String APPROVED = "approved";
	private static final int MAX_RANGE_DAYS = 60;

	record Request(long id, Attendance.User user, String kind, LocalDate startDate, LocalDate endDate, int days,
		String note, String status, Attendance.User decidedBy, LocalDateTime decidedAt, String decisionNote,
		LocalDateTime createdAt) {
	}

	/**
	 * @param pending       bekleyen yillik izin gunleri (kalandan dusulmez, talepte hesaba katilir)
	 * @param daysByKind    onayli izin gunleri, ture gore
	 */
	record Summary(int year, int allowance, int used, int pending, int remaining, Map<String, Integer> daysByKind,
		List<Request> requests) {
	}

	record Balance(Attendance.User user, int year, int allowance, int used, int pending, int remaining) {
	}

	record CreateRequest(String kind, LocalDate startDate, LocalDate endDate, String note) {
	}

	record DecisionRequest(String note) {
	}

	record AllowanceRequest(Long userId, Integer year, Integer days) {
	}

	private record LeaveRow(long id, long userId, String userName, String kind, LocalDate startDate, LocalDate endDate,
		int days, String note, String status, Long decidedById, String decidedByName, LocalDateTime decidedAt,
		String decisionNote, LocalDateTime createdAt) {

		Request request() {
			return new Request(id, new Attendance.User(userId, userName), kind, startDate, endDate, days, note,
				status, decidedById == null ? null : new Attendance.User(decidedById, decidedByName), decidedAt,
				decisionNote, createdAt);
		}

	}

	private record Used(long userId, String kind, String status, int days) {
	}

	private static final String SELECT = """
		select l.id, l.user_id, u.name as user_name, l.kind, l.start_date, l.end_date, l.days, l.note, l.status,
			l.decided_by_user_id as decided_by_id, d.name as decided_by_name, l.decided_at, l.decision_note,
			l.created_at
		from leave_requests l
		join users u on u.id = l.user_id
		left join users d on d.id = l.decided_by_user_id
		""";

	private final JdbcClient jdbc;
	private final WorkSchedules schedules;
	private final AttendanceSettings settings;
	private final int defaultAllowance;

	Leaves(JdbcClient jdbc, WorkSchedules schedules, AttendanceSettings settings,
		@Value("${olive.attendance.annual-leave-days:14}") int defaultAllowance) {
		this.jdbc = jdbc;
		this.schedules = schedules;
		this.settings = settings;
		this.defaultAllowance = defaultAllowance;
	}

	@Transactional(readOnly = true)
	Summary mine(long userId, Integer year) {
		int y = year == null ? today().getYear() : year;
		Balance balance = balances(y, userId).getOrDefault(userId,
			new Balance(null, y, allowance(userId, y), 0, 0, allowance(userId, y)));
		Map<String, Integer> byKind = new LinkedHashMap<>();
		List<Request> requests = jdbc.sql(SELECT + """
			 where l.user_id = :user and (extract(year from l.start_date) = :year or l.status = 'pending')
			order by l.start_date desc, l.id desc
			""").param("user", userId).param("year", y).query(LeaveRow.class).list().stream().map(LeaveRow::request).toList();
		for (Request request : requests) {
			if (APPROVED.equals(request.status()) && request.startDate().getYear() == y) {
				byKind.merge(request.kind(), request.days(), Integer::sum);
			}
		}
		return new Summary(y, balance.allowance(), balance.used(), balance.pending(), balance.remaining(), byKind,
			requests);
	}

	@Transactional
	Request create(long userId, CreateRequest request) {
		ValidationErrors errors = new ValidationErrors();
		if (request.kind() == null || !KINDS.contains(request.kind())) {
			errors.add("kind", MessageKeys.IN);
		}
		if (request.startDate() == null) {
			errors.add("start_date", MessageKeys.REQUIRED);
		}
		if (request.endDate() == null) {
			errors.add("end_date", MessageKeys.REQUIRED);
		}
		errors.throwIfAny();
		if (request.endDate().isBefore(request.startDate())) {
			errors.add("end_date", "Bitiş tarihi başlangıçtan önce olamaz.");
		} else if (request.startDate().plusDays(MAX_RANGE_DAYS).isBefore(request.endDate())) {
			errors.add("end_date", "Tek talep en fazla " + MAX_RANGE_DAYS + " gün olabilir.");
		}
		errors.throwIfAny();
		int days = workdays(userId, request.startDate(), request.endDate());
		if (days == 0) {
			throw new BusinessRuleException("Seçilen günlerde çalışma gününüz yok.");
		}
		Boolean overlaps = jdbc.sql("""
			select exists (select 1 from leave_requests where user_id = :user and status in ('pending', 'approved')
				and start_date <= :end and end_date >= :start)
			""").param("user", userId).param("start", request.startDate()).param("end", request.endDate())
			.query(Boolean.class).single();
		if (overlaps) {
			throw new BusinessRuleException("Bu tarihlerde başka bir izin talebiniz var.");
		}
		if (ANNUAL.equals(request.kind())) {
			int year = request.startDate().getYear();
			Balance balance = balance(userId, year);
			int left = balance.remaining() - balance.pending();
			if (days > left) {
				throw new BusinessRuleException("Yıllık izin hakkınız yetmiyor: %d gün istendi, %d gün kaldı."
					.formatted(days, Math.max(0, left)));
			}
		}
		LocalDateTime now = Timestamps.now();
		long id = jdbc.sql("""
			insert into leave_requests (user_id, kind, start_date, end_date, days, note, created_at, updated_at)
			values (:user, :kind, :start, :end, :days, :note, :now, :now) returning id
			""").param("user", userId).param("kind", request.kind()).param("start", request.startDate())
			.param("end", request.endDate()).param("days", days).param("note", blank(request.note()))
			.param("now", now).query(Long.class).single();
		return get(id);
	}

	/** Kendi talebini geri ceker: bekleyen ya da henuz baslamamis onayli. */
	@Transactional
	Request cancel(long userId, long id) {
		Request request = get(id);
		if (request.user().id() != userId) {
			throw new ModelNotFoundException("LeaveRequest", id);
		}
		boolean cancellable = PENDING.equals(request.status())
			|| APPROVED.equals(request.status()) && request.startDate().isAfter(today());
		if (!cancellable) {
			throw new BusinessRuleException("Bu izin artık geri çekilemez.");
		}
		setStatus(id, "cancelled", null, null);
		return get(id);
	}

	@Transactional(readOnly = true)
	List<Request> list(String status, Integer year, Long userId) {
		return jdbc.sql(SELECT + """
			 where (cast(:status as varchar) is null or l.status = :status)
				and (cast(:year as integer) is null or extract(year from l.start_date) = :year)
				and (cast(:user as bigint) is null or l.user_id = :user)
			order by case when l.status = 'pending' then 0 else 1 end, l.start_date desc, l.id desc
			""").param("status", status).param("year", year).param("user", userId).query(LeaveRow.class).list().stream()
			.map(LeaveRow::request).toList();
	}

	@Transactional
	Request decide(long id, boolean approve, long decidedBy, DecisionRequest decision) {
		Request request = get(id);
		if (!PENDING.equals(request.status())) {
			throw new BusinessRuleException("Bu talep zaten sonuçlanmış.");
		}
		if (approve && ANNUAL.equals(request.kind())) {
			Balance balance = balance(request.user().id(), request.startDate().getYear());
			if (request.days() > balance.remaining()) {
				throw new BusinessRuleException("%s için yıllık izin hakkı yetmiyor: %d gün istendi, %d gün kaldı."
					.formatted(request.user().name(), request.days(), balance.remaining()));
			}
		}
		setStatus(id, approve ? APPROVED : "rejected", decidedBy, decision == null ? null : blank(decision.note()));
		return get(id);
	}

	/** Sirketin butun calisanlarinin o yilki izin durumu, ada gore. */
	@Transactional(readOnly = true)
	List<Balance> balances(int year) {
		Map<Long, Balance> computed = balances(year, null);
		return jdbc.sql("select id, name from users order by lower(name), id").query(Attendance.User.class).list()
			.stream().map(u -> {
				Balance b = computed.get(u.id());
				int allowance = b == null ? allowance(u.id(), year) : b.allowance();
				return b == null ? new Balance(u, year, allowance, 0, 0, allowance)
					: new Balance(u, year, b.allowance(), b.used(), b.pending(), b.remaining());
			}).toList();
	}

	@Transactional
	Balance setAllowance(AllowanceRequest request) {
		ValidationErrors errors = new ValidationErrors();
		if (request.userId() == null) {
			errors.add("user_id", MessageKeys.REQUIRED);
		}
		if (request.year() == null) {
			errors.add("year", MessageKeys.REQUIRED);
		}
		if (request.days() == null || request.days() < 0 || request.days() > 366) {
			errors.add("days", "İzin hakkı 0 ile 366 gün arasında olmalı.");
		}
		errors.throwIfAny();
		Attendance.User user = jdbc.sql("select id, name from users where id = :id").param("id", request.userId())
			.query(Attendance.User.class).optional()
			.orElseThrow(() -> new BusinessRuleException("Kullanıcı bulunamadı."));
		LocalDateTime now = Timestamps.now();
		jdbc.sql("""
			insert into leave_allowances (user_id, year, days, created_at, updated_at)
			values (:user, :year, :days, :now, :now)
			on conflict (user_id, year) do update set days = excluded.days, updated_at = excluded.updated_at
			""").param("user", user.id()).param("year", request.year()).param("days", request.days())
			.param("now", now).update();
		Balance b = balance(user.id(), request.year());
		return new Balance(user, b.year(), b.allowance(), b.used(), b.pending(), b.remaining());
	}

	/** Araliktaki onayli izin gunleri: kisi -> gun -> tur (mesai raporu). */
	Map<Long, Map<LocalDate, String>> approvedDays(Set<Long> userIds, LocalDate from, LocalDate to) {
		Map<Long, Map<LocalDate, String>> result = new HashMap<>();
		if (userIds.isEmpty()) {
			return result;
		}
		jdbc.sql("""
			select user_id, kind, start_date, end_date from leave_requests
			where status = 'approved' and user_id in (:users) and start_date <= :to and end_date >= :from
			""").param("users", userIds).param("from", from).param("to", to).query(rs -> {
				long user = rs.getLong("user_id");
				String kind = rs.getString("kind");
				LocalDate start = rs.getObject("start_date", LocalDate.class);
				LocalDate end = rs.getObject("end_date", LocalDate.class);
				Map<LocalDate, String> days = result.computeIfAbsent(user, u -> new HashMap<>());
				for (LocalDate d = start.isBefore(from) ? from : start; !d.isAfter(end) && !d.isAfter(to);
					d = d.plusDays(1)) {
					days.put(d, kind);
				}
			});
		return result;
	}

	/** Is gunleri: kisinin sabit planinin calisma gunleri, yoksa Pazartesi-Cuma. */
	int workdays(long userId, LocalDate from, LocalDate to) {
		WorkSchedules.Arrangement arrangement = schedules.arrangements(List.of(userId))
			.getOrDefault(userId, WorkSchedules.Arrangement.DEFAULT);
		Map<Integer, WorkSchedules.Day> plan = WorkSchedules.FIXED.equals(arrangement.kind())
			? schedules.effective(List.of(userId)).getOrDefault(userId, Map.of()) : Map.of();
		int count = 0;
		for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
			if (plan.isEmpty()) {
				count += d.getDayOfWeek().getValue() <= DayOfWeek.FRIDAY.getValue() ? 1 : 0;
			} else {
				WorkSchedules.Day day = schedules.dayOf(plan, d);
				count += day != null && day.plannedMinutes() > 0 ? 1 : 0;
			}
		}
		return count;
	}

	private Balance balance(long userId, int year) {
		int allowance = allowance(userId, year);
		return balances(year, userId).getOrDefault(userId, new Balance(null, year, allowance, 0, 0, allowance));
	}

	/** @param userId bos ise yilda yillik izni olan herkes */
	private Map<Long, Balance> balances(int year, Long userId) {
		Map<Long, int[]> sums = new HashMap<>();
		jdbc.sql("""
			select user_id, kind, status, sum(days) as days from leave_requests
			where kind = 'annual' and status in ('pending', 'approved') and extract(year from start_date) = :year
				and (cast(:user as bigint) is null or user_id = :user)
			group by user_id, kind, status
			""").param("year", year).param("user", userId).query(Used.class).list().forEach(u -> {
				int[] s = sums.computeIfAbsent(u.userId(), k -> new int[2]);
				s[APPROVED.equals(u.status()) ? 0 : 1] += u.days();
			});
		Map<Long, Balance> result = new HashMap<>();
		sums.forEach((user, s) -> {
			int allowance = allowance(user, year);
			result.put(user, new Balance(null, year, allowance, s[0], s[1], allowance - s[0]));
		});
		return result;
	}

	private int allowance(long userId, int year) {
		return jdbc.sql("select days from leave_allowances where user_id = :user and year = :year")
			.param("user", userId).param("year", year).query(Integer.class).optional().orElse(defaultAllowance);
	}

	private void setStatus(long id, String status, Long by, String note) {
		LocalDateTime now = Timestamps.now();
		jdbc.sql("""
			update leave_requests set status = :status, decided_by_user_id = coalesce(:by, decided_by_user_id),
				decided_at = case when cast(:by as bigint) is null then decided_at else :now end,
				decision_note = coalesce(:note, decision_note), updated_at = :now
			where id = :id
			""").param("status", status).param("by", by).param("note", note).param("now", now).param("id", id)
			.update();
	}

	private Request get(long id) {
		return jdbc.sql(SELECT + " where l.id = :id").param("id", id).query(LeaveRow.class).optional()
			.map(LeaveRow::request).orElseThrow(() -> new ModelNotFoundException("LeaveRequest", id));
	}

	private LocalDate today() {
		return settings.local(Timestamps.now()).toLocalDate();
	}

	private static String blank(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

}
