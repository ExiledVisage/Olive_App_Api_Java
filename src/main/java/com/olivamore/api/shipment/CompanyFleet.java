package com.olivamore.api.shipment;

import com.olivamore.api.shared.tenant.CompanyWideReads;
import com.olivamore.api.shared.time.Timestamps;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Sirket geneli araclar ve soforler (docs/COMPANY_OVERVIEW.md 3). Araclar fabrika panelinin durumlari, fabrika
 * secilmeden; soforler aractaysa aracin durumu, degilse mesai durumu.
 */
@Service
class CompanyFleet {

	/** Soforun bugunku hali: aractaysa aracin durumu, degilse {@code at_work}, {@code on_leave} ya da {@code off}. */
	static final List<String> DRIVER_ORDER = List.of("on_road", "arrived", "returning", "boarded", "at_work",
		"on_leave", "off");

	/**
	 * @param state       {@link #DRIVER_ORDER}
	 * @param since       aracin durumu ya da mesaiye giris
	 * @param factoryName mesaideyse hangi fabrikada
	 */
	record Driver(Long userId, String name, String state, Long vehicleId, String plate, String toName,
		Integer speedKmh, LocalDateTime since, String factoryName) {
	}

	private record Person(long userId, String name, String insideFactory, LocalDateTime insideSince,
		boolean onLeave) {
	}

	private final JdbcClient jdbc;
	private final CompanyWideReads companyWide;
	private final VehicleStatuses statuses;
	private final Duration forgottenAfter;

	CompanyFleet(JdbcClient jdbc, CompanyWideReads companyWide, VehicleStatuses statuses,
		@Value("${olive.attendance.forgotten-after:16h}") Duration forgottenAfter) {
		this.jdbc = jdbc;
		this.companyWide = companyWide;
		this.statuses = statuses;
		this.forgottenAfter = forgottenAfter;
	}

	@Transactional(readOnly = true)
	List<VehicleStatuses.Status> vehicles(boolean withLoad, boolean withPosition) {
		return statuses.all(null, withLoad, withPosition);
	}

	/**
	 * Sofor rolundeki herkes (admin haric) ve hesabi olmadan arac sureni; aractakiler once. Konum {@code withPosition}
	 * ister.
	 */
	@Transactional(readOnly = true)
	List<Driver> drivers(boolean withPosition) {
		List<VehicleStatuses.Status> vehicles = statuses.all(null, false, withPosition).stream()
			.filter(v -> v.driverName() != null && !"idle".equals(v.state())).toList();
		Map<Long, VehicleStatuses.Status> byUser = vehicles.stream().filter(v -> v.driverUserId() != null)
			.collect(Collectors.toMap(VehicleStatuses.Status::driverUserId, Function.identity(), (a, b) -> a));
		List<Person> people = companyWide.read(() -> jdbc.sql("""
			select u.id as user_id, u.name, inside.factory as inside_factory, inside.occurred_at as inside_since,
				exists (select 1 from leave_requests l where l.user_id = u.id and l.status = 'approved'
					and cast(:today as date) between l.start_date and l.end_date) as on_leave
			from users u
			left join lateral (
				select f.name as factory, e.occurred_at, e.kind from attendance_events e
				join factories f on f.id = e.factory_id
				where e.user_id = u.id and e.voided_at is null
				order by e.occurred_at desc, e.id desc limit 1
			) last on true
			left join lateral (select last.factory, last.occurred_at
				where last.kind = 'in' and last.occurred_at >= :since) inside on true
			where exists (select 1 from user_roles ur join roles r on r.id = ur.role_id and r.name <> 'admin'
					join role_permissions rp on rp.role_id = r.id
					join permissions p on p.id = rp.permission_id and p.name = 'shipment.drive'
					where ur.user_id = u.id)
				or u.id in (:drivers)
			""").param("today", Timestamps.now().toLocalDate())
			.param("since", Timestamps.now().minus(forgottenAfter))
			.param("drivers", byUser.isEmpty() ? List.of(-1L) : List.copyOf(byUser.keySet()))
			.query(Person.class).list());
		List<Driver> drivers = new ArrayList<>();
		for (Person person : people) {
			VehicleStatuses.Status vehicle = byUser.get(person.userId());
			if (vehicle != null) {
				drivers.add(onVehicle(person.userId(), person.name(), vehicle));
			} else if (person.insideFactory() != null) {
				drivers.add(new Driver(person.userId(), person.name(), "at_work", null, null, null, null,
					person.insideSince(), person.insideFactory()));
			} else {
				drivers.add(new Driver(person.userId(), person.name(), person.onLeave() ? "on_leave" : "off", null,
					null, null, null, null, null));
			}
		}
		vehicles.stream().filter(v -> v.driverUserId() == null)
			.forEach(v -> drivers.add(onVehicle(null, v.driverName(), v)));
		drivers.sort(Comparator.comparingInt((Driver d) -> DRIVER_ORDER.indexOf(d.state()))
			.thenComparing(Driver::name, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
		return drivers;
	}

	private static Driver onVehicle(Long userId, String name, VehicleStatuses.Status vehicle) {
		return new Driver(userId, Objects.requireNonNullElse(name, vehicle.driverName()), vehicle.state(),
			vehicle.vehicleId(), vehicle.plate(), vehicle.toName(), vehicle.speedKmh(), vehicle.since(), null);
	}

}
