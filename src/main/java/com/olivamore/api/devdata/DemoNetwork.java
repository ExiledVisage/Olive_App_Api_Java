package com.olivamore.api.devdata;

import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.time.Timestamps;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static com.olivamore.api.devdata.DemoFactory.body;

/**
 * Iki fabrikali demo sirketinin fabrika agi (docs/FACTORY_NETWORK.md 11): turler, soforler, firmalar, araclar, son
 * uc haftanin sevkiyatlari ve rotalari, son gun yoldaki araclar ve zeytin toplama seferleri. Fabrikalarin akisi
 * bittikten sonra eklenir, onun verisini degistirmez; istekler API'den, yalniz turler, sofor hesaplari, yoklamalari
 * ve konumlar SQL ile. Saatler UTC.
 */
final class DemoNetwork {

	/** Yol uzerinden gecilen noktalar (enlem, boylam), ilk fabrikadan ikinciye; firmanin deposu ikinci nokta. */
	private static final Map<String, double[][]> ROADS = Map.of(
		"anadoluzeytin", new double[][] {{39.3190, 26.6950}, {39.2100, 26.7800}, {39.1150, 26.9300}, {39.1200, 27.1800},
			{39.0870, 27.3830}, {39.1860, 27.6050}, {39.1060, 27.6690}, {38.9180, 27.8370}},
		"milasyayla", new double[][] {{37.3160, 27.7840}, {37.2450, 27.6900}, {37.1750, 27.6050}, {37.1300, 27.5500},
			{37.0800, 27.4600}, {37.0340, 27.4300}});

	private static final double SPEED_KMH = 62;

	private record Driver(long id, String email, DemoApi api) {
	}

	private final JdbcTemplate jdbc;
	private final TenantContext.Company company;
	private final DemoCompanies.Profile profile;
	private final LocalDate lastDay;
	private final DemoApi first;
	private final DemoApi second;
	private final String admin;
	private final double[][] road;
	private final Random random;

	DemoNetwork(JdbcTemplate jdbc, TenantContext.Company company, DemoCompanies.Profile profile, int port,
		LocalDate lastDay) {
		this.jdbc = jdbc;
		this.company = company;
		this.profile = profile;
		this.lastDay = lastDay;
		this.first = new DemoApi(port, 1);
		this.second = new DemoApi(port, 2);
		this.admin = "admin@" + profile.domain();
		this.road = ROADS.get(profile.slug());
		this.random = new Random(profile.slug().hashCode() * 31L);
	}

	static boolean fits(DemoCompanies.Profile profile) {
		return ROADS.containsKey(profile.slug());
	}

	void run() {
		at(lastDay.minusDays(22).atTime(6, 0));
		kinds();
		Driver north = driver(0, "Rıza Aktaş");
		Driver south = driver(1, "Hakan Uysal");
		String place = profile.factories().getFirst().name();
		long buyer = partner("Kuzey Gıda Toptan", "KZG", "is_buyer", road[1], place + " deposu");
		long sender = partner("Cam Ambalaj Sanayi", "CAM", "is_sender", road[2], "Fabrika");
		long carrier = partner("Yıldız Nakliyat", "YLZ", "is_carrier", null, null);
		long tanker = vehicle("10 OLS 101", "Tanker", "capacity_liters", 18000, "owner_type", "factory", "factory_id", 1);
		long truck = vehicle("45 OLS 202", "Kamyon", "capacity_kg", 12000, "owner_type", "factory", "factory_id", 2);
		long van = vehicle("35 OLS 303", "Kamyonet", "capacity_kg", 1500, "owner_type", "company");
		long hired = vehicle("35 YLZ 44", "Tanker", "capacity_liters", 22000, "owner_type", "partner", "partner_id",
			carrier);
		vehicle("35 KRL 55", "Kamyon", "capacity_kg", 10000, "owner_type", "rented", "rented_from", "Ege Filo Kiralama",
			"rental_ends_on", lastDay.plusMonths(2).toString());
		board(north, tanker);
		board(south, truck);

		history(north, south, van, truck);
		packaging(south, truck);
		pickupDone(north, van);
		cargo(buyer);
		today(north, south, tanker, truck, hired, buyer, sender);
		attendance(north, 1);
		attendance(south, 2);
	}

	// ---- tanimlar ----------------------------------------------------------

	/** Ilk fabrika butun isleri yapar; ikincisi sikar ve dagitir: dolum ve ambalaj menuleri gorunmez. */
	private void kinds() {
		owner(() -> {
			kinds(1, "pressing", "packaging", "distribution");
			kinds(2, "pressing", "distribution");
		});
	}

	private void kinds(long factory, String... kinds) {
		for (String kind : kinds) {
			jdbc.update("insert into factory_kind_assignments (factory_id, kind_key) values (?, ?)", factory, kind);
			jdbc.update("""
				insert into factory_menus (factory_id, menu_key)
				select ?, menu_key from platform.factory_kind_menus where kind_key = ? on conflict do nothing
				""", factory, kind);
		}
	}

	/** Sofor rolu yalniz sefer yurutur; hesap {@code sofor.<fabrika>@...}, konum metnini onaylamis. */
	private Driver driver(int factory, String name) {
		String email = "sofor." + profile.factories().get(factory).key() + "@" + profile.domain();
		long id = TenantContext.asOwner(company, () -> {
			jdbc.update("insert into roles (name) select 'driver' where not exists (select 1 from roles where name = 'driver')");
			jdbc.update("""
				insert into role_permissions (role_id, permission_id)
				select r.id, p.id from roles r, permissions p where r.name = 'driver' and p.name = 'shipment.drive'
				on conflict do nothing
				""");
			Long user = jdbc.queryForObject("""
				insert into platform.users (company_id, name, email, password, email_verified_at, created_at, updated_at)
				values (?, ?, ?, ?, ?, ?, ?) returning id
				""", Long.class, company.id(), name, email, DemoStaff.PASSWORD_123, now(), now(), now());
			jdbc.update("insert into user_roles (user_id, role_id) select ?, id from roles where name = 'driver'", user);
			jdbc.update("insert into user_factories (user_id, factory_id) values (?, ?)", user, factory + 1L);
			jdbc.update("insert into location_notices (user_id, version, accepted_at) values (?, 1, ?)", user, now());
			return user;
		});
		return new Driver(id, email, factory == 0 ? first : second);
	}

	private long partner(String name, String code, String role, double[] place, String site) {
		List<Object> sites = new ArrayList<>();
		if (place != null) {
			sites.add(body("name", site, "latitude", place[0], "longitude", place[1]));
		}
		return DemoApi.id(first.post(admin, "/api/partners", body("name", name, "code", code, role, true, "phone",
			"0232 000 00 0" + (1 + random.nextInt(9)), "sites", sites)));
	}

	private long vehicle(String plate, String type, Object... fields) {
		Long typeId = company(() -> jdbc.queryForObject("select id from vehicle_types where name = ?", Long.class, type));
		Map<String, Object> vehicle = body(fields);
		vehicle.putAll(body("plate", plate, "vehicle_type_id", typeId, "inspection_until",
			lastDay.plusMonths(4 + random.nextInt(12)).toString(), "insurance_until",
			lastDay.plusMonths(1 + random.nextInt(11)).toString()));
		return DemoApi.id(first.post(admin, "/api/vehicles", vehicle));
	}

	private void board(Driver driver, long vehicle) {
		String code = first.get(admin, "/api/vehicles/" + vehicle + "/qr").get("data").get("code").asString();
		driver.api().post(driver.email(), "/api/me/vehicle/board", body("code", code));
	}

	// ---- gecmis --------------------------------------------------------------

	/** Fabrikalar arasi stok disi yukler, sirayla iki yonde; biri eksik teslim. */
	private void history(Driver north, Driver south, long van, long truck) {
		List<Object[]> loads = List.of(new Object[] {"Boş zeytin kasası", 240, "adet"},
			new Object[] {"Laboratuvar numunesi", 12, "koli"}, new Object[] {"Palet", 30, "adet"},
			new Object[] {"Boş zeytin kasası", 180, "adet"}, new Object[] {"Kompresör yedek parçası", 4, "koli"},
			new Object[] {"Temizlik malzemesi", 16, "koli"});
		int[] daysAgo = {20, 17, 13, 10, 6, 3};
		for (int i = 0; i < loads.size(); i++) {
			boolean outward = i % 2 == 0;
			Driver driver = outward ? north : south;
			Object[] load = loads.get(i);
			LocalDateTime start = lastDay.minusDays(daysAgo[i]).atTime(6, random.nextInt(50));
			at(start.minusHours(1));
			long id = shipment(outward ? first : second, body("to_factory_id", outward ? 2 : 1, "vehicle_id",
				outward ? van : truck, "driver_user_id", driver.id(), "planned_at", start + ":00Z", "lines",
				List.of(body("kind", "other", "description", load[0], "quantity", load[1], "unit", load[2]))));
			LocalDateTime arrived = drive(driver, id, outward, start);
			at(arrived.plusMinutes(12));
			int missing = i == 3 ? 6 : 0;
			deliver(outward ? second : first, id, missing, null);
		}
	}

	/** Stok bagli: ikinci fabrikanin fazla ambalaji ilkine; ayni lot numarasiyla girer. */
	private void packaging(Driver driver, long truck) {
		LocalDateTime start = lastDay.minusDays(2).atTime(6, 15);
		at(start.minusMinutes(40));
		JsonNode source = largest(second, "packaging", null);
		long id = shipment(second, body("to_factory_id", 1, "vehicle_id", truck, "driver_user_id", driver.id(), "note",
			"Dolum hattı için ek ambalaj", "lines", List.of(body("kind", "packaging", "packaging_lot_id",
				source.get("packaging_lot_id"), "quantity",
				Math.max(1, source.get("available").decimalValue().longValue() / 10)))));
		at(drive(driver, id, false, start).plusMinutes(15));
		deliver(first, id, 0, null);
	}

	/** Dun tamamlanan toplama: partileri tartilmis, islenmeyi bekliyor. */
	private void pickupDone(Driver driver, long van) {
		LocalDateTime start = lastDay.minusDays(1).atTime(5, 45);
		at(start.minusHours(14));
		JsonNode pickup = pickup(first, 1, driver, van, start, 0);
		long id = pickup.get("id").asLong();
		at(start);
		driver.api().post(driver.email(), "/api/me/trips/" + id + "/depart", Map.of());
		List<Object> weights = new ArrayList<>();
		LocalDateTime time = start;
		for (JsonNode stop : pickup.get("pickup").get("stops")) {
			long kg = stop.get("estimated_kg").decimalValue().longValue();
			time = time.plusMinutes(50);
			at(time);
			driver.api().post(driver.email(), "/api/me/trips/" + id + "/stops/" + stop.get("id") + "/collect",
				body("estimated_kg", kg));
			weights.add(body("id", stop.get("id"), "quantity_kg", kg - 35 + random.nextInt(70)));
		}
		at(time.plusMinutes(45));
		driver.api().post(driver.email(), "/api/me/trips/" + id + "/arrive", Map.of());
		positions(id, loop(road[0], road[1]), start, now());
		at(now().plusMinutes(20));
		first.post(admin, "/api/pickups/" + id + "/weigh", body("stops", weights));
	}

	private void cargo(long buyer) {
		at(lastDay.minusDays(1).atTime(12, 30));
		long id = shipment(first, body("to_partner_id", buyer, "carrier_name", "Örnek Kargo", "tracking_number",
			"7300512846", "lines", List.of(body("kind", "other", "description", "Tadım numunesi", "quantity", 2, "unit",
				"koli"))));
		first.post(admin, "/api/shipments/" + id + "/depart", Map.of());
	}

	// ---- son gun -------------------------------------------------------------

	/** Canli harita dolu olsun: fabrikalarin akisi 15:30'da biter, yoldakiler 15:33'te cikar. */
	private void today(Driver north, Driver south, long tanker, long truck, long hired, long buyer, long sender) {
		at(lastDay.atTime(15, 31));
		Long site = company(() -> jdbc.queryForObject("select min(id) from partner_sites where partner_id = ?",
			Long.class, buyer));
		JsonNode oil = largest(first, "bulk", "OLIVE_OIL_GEMLIK");
		long toSecond = shipment(first, body("to_factory_id", 2, "vehicle_id", tanker, "driver_user_id", north.id(),
			"lines", List.of(oil(oil, 4))));
		long toBuyer = shipment(first, body("to_partner_id", buyer, "to_site_id", site, "vehicle_id", hired,
			"driver_name", "Veli Taşkın", "driver_phone", "0532 000 00 00", "carrier_name", "Yıldız Nakliyat", "lines",
			List.of(oil(oil, 8))));
		at(lastDay.atTime(15, 33));
		first.post(north.email(), "/api/me/trips/" + toSecond + "/depart", Map.of());
		first.post(admin, "/api/shipments/" + toBuyer + "/depart", Map.of());
		positions(toSecond, road, now(), now().plusMinutes(24));

		JsonNode pickup = pickup(second, 2, south, truck, lastDay.atTime(15, 30), 2);
		long olives = pickup.get("id").asLong();
		at(lastDay.atTime(15, 34));
		second.post(south.email(), "/api/me/trips/" + olives + "/depart", Map.of());
		positions(olives, loop(road[road.length - 1], road[road.length - 2]), now(), now().plusMinutes(22));
		at(lastDay.atTime(15, 52));
		second.post(south.email(), "/api/me/trips/" + olives + "/stops/" + pickup.get("pickup").get("stops").get(0)
			.get("id") + "/collect", body("estimated_kg", 1400));

		// Firmaya giden teslim edildi, gelis yolu paylasildi
		at(lastDay.atTime(15, 55));
		deliver(first, toBuyer, 0, "Nuri Bey");
		first.put(admin, "/api/shipments/" + toBuyer + "/share", body("measurements", true, "harvest", true));

		// Yarin: hesapsiz soforun baglantisi hazir, firmadan sise bekleniyor
		at(lastDay.atTime(15, 56));
		long tomorrow = shipment(first, body("to_partner_id", buyer, "to_site_id", site, "vehicle_id", hired,
			"driver_name", "Veli Taşkın", "driver_phone", "0532 000 00 00", "carrier_name", "Yıldız Nakliyat",
			"planned_at", lastDay.plusDays(1).atTime(7, 0) + ":00Z", "lines", List.of(oil(oil, 10))));
		first.put(admin, "/api/shipments/" + tomorrow + "/driver-link", Map.of());
		shipment(first, body("from_partner_id", sender, "planned_at", lastDay.plusDays(1).atTime(9, 0) + ":00Z", "lines",
			List.of(body("kind", "other", "description", "Cam şişe paleti", "quantity", 6, "unit", "palet"))));
	}

	// ---- adimlar -------------------------------------------------------------

	private long shipment(DemoApi api, Map<String, Object> request) {
		return DemoApi.id(api.post(admin, "/api/shipments", request));
	}

	/** Sofor yola cikar, yolu gider, varisini bildirir; varis ani doner. */
	private LocalDateTime drive(Driver driver, long id, boolean outward, LocalDateTime start) {
		at(start);
		driver.api().post(driver.email(), "/api/me/trips/" + id + "/depart", Map.of());
		double[][] way = outward ? road : reversed(road);
		LocalDateTime arrived = start.plusMinutes(Math.round(kilometers(way) / SPEED_KMH * 60));
		positions(id, way, start, arrived);
		at(arrived);
		driver.api().post(driver.email(), "/api/me/trips/" + id + "/arrive", Map.of());
		return arrived;
	}

	/** @param missing ilk satirda eksik gelen; varsa nedeni yazilir */
	private void deliver(DemoApi api, long id, int missing, String receiver) {
		List<Object> lines = new ArrayList<>();
		for (JsonNode line : api.get(admin, "/api/shipments/" + id).get("data").get("lines")) {
			BigDecimal quantity = line.get("quantity").decimalValue();
			lines.add(body("id", line.get("id"), "received_quantity",
				lines.isEmpty() ? quantity.subtract(BigDecimal.valueOf(missing)) : quantity));
		}
		api.post(admin, "/api/shipments/" + id + "/deliver", body("receiver_name", receiver, "reason",
			missing > 0 ? "Kasaların " + missing + " tanesi kırık çıktı" : null, "lines", lines));
	}

	/** Iki tarladan toplama; {@code offset} hangi tedarikcilerden. */
	private JsonNode pickup(DemoApi api, long factory, Driver driver, long vehicle, LocalDateTime planned, int offset) {
		List<Object> stops = TenantContext.inCompany(company, factory, () -> {
			Ids ids = new Ids(jdbc);
			List<Object> list = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				Ids.SupplierField source = ids.suppliers().get((offset + i) % ids.suppliers().size());
				list.add(body("supplier_id", source.supplierId(), "supplier_field_id", source.fieldId(),
					"production_line_id", ids.line(1), "production_product_type_id",
					ids.type(DemoFactory.Cultivar.GEMLIK.olive), "estimated_kg", 1200 + 150 * random.nextInt(8)));
			}
			return list;
		});
		return api.post(admin, "/api/pickups", body("vehicle_id", vehicle, "driver_user_id", driver.id(), "planned_at",
			planned + ":00Z", "stops", stops)).get("data");
	}

	/** Eldekinin {@code share}'de biri, en cok 1500. */
	private static Map<String, Object> oil(JsonNode source, int share) {
		return body("kind", "bulk", "material_id", source.get("material_id"), "quantity",
			Math.max(1, Math.min(1500, source.get("available").decimalValue().longValue() / share)));
	}

	private JsonNode largest(DemoApi api, String kind, String type) {
		Long typeId = type == null ? null
			: company(() -> jdbc.queryForObject("select id from production_product_types where code = ?", Long.class, type));
		JsonNode best = null;
		for (JsonNode source : api.get(admin, "/api/shipment-sources?kind=" + kind).get("data")) {
			if ((typeId == null || source.get("production_product_type_id").asLong() == typeId)
				&& (best == null || source.get("available").decimalValue()
					.compareTo(best.get("available").decimalValue()) > 0)) {
				best = source;
			}
		}
		if (best == null) {
			throw new IllegalStateException("Demo sevkiyati icin stok yok: " + kind);
		}
		return best;
	}

	// ---- konum ---------------------------------------------------------------

	/** Yol boyunca yarim dakikada bir nokta, kucuk sapmayla; sure yolun sonundan once biterse arac yoldadir. */
	private void positions(long shipment, double[][] way, LocalDateTime from, LocalDateTime to) {
		double length = kilometers(way);
		double speed = Math.min(SPEED_KMH, length / Math.max(1, Duration.between(from, to).toSeconds()) * 3600);
		if (length / SPEED_KMH * 3600 > Duration.between(from, to).toSeconds()) {
			speed = SPEED_KMH;
		}
		List<Object[]> points = new ArrayList<>();
		for (LocalDateTime at = from; !at.isAfter(to); at = at.plusSeconds(30)) {
			double[] p = along(way, speed * Duration.between(from, at).toSeconds() / 3600);
			points.add(new Object[] {shipment, at, p[0] + noise(), p[1] + noise(),
				(speed + random.nextInt(11) - 5) / 3.6, 5 + random.nextInt(12)});
		}
		owner(() -> jdbc.batchUpdate("""
			insert into vehicle_positions (shipment_id, recorded_at, lat, lon, speed_mps, accuracy_m)
			values (?, ?, ?, ?, ?, ?) on conflict do nothing
			""", points));
	}

	private double noise() {
		return (random.nextDouble() - 0.5) * 0.0002;
	}

	private static double[] along(double[][] way, double kilometers) {
		double left = kilometers;
		for (int i = 1; i < way.length; i++) {
			double leg = distance(way[i - 1], way[i]);
			if (left <= leg) {
				double part = left / leg;
				return new double[] {way[i - 1][0] + (way[i][0] - way[i - 1][0]) * part,
					way[i - 1][1] + (way[i][1] - way[i - 1][1]) * part};
			}
			left -= leg;
		}
		return way[way.length - 1];
	}

	/** Fabrikadan yola dogru cikip ucgen cizerek donen toplama turu. */
	private static double[][] loop(double[] home, double[] toward) {
		double lat = (toward[0] - home[0]) * 0.6;
		double lon = (toward[1] - home[1]) * 0.6;
		return new double[][] {home, {home[0] + lat, home[1] + lon},
			{home[0] + lat * 0.8 + 0.02, home[1] + lon * 0.5}, home};
	}

	private static double kilometers(double[][] way) {
		double sum = 0;
		for (int i = 1; i < way.length; i++) {
			sum += distance(way[i - 1], way[i]);
		}
		return sum;
	}

	private static double distance(double[] a, double[] b) {
		double north = (b[0] - a[0]) * 111.2;
		double east = (b[1] - a[1]) * 111.2 * Math.cos(Math.toRadians((a[0] + b[0]) / 2));
		return Math.hypot(north, east);
	}

	private static double[][] reversed(double[][] way) {
		double[][] back = new double[way.length][];
		for (int i = 0; i < way.length; i++) {
			back[i] = way[way.length - 1 - i];
		}
		return back;
	}

	// ---- yoklama -------------------------------------------------------------

	/** Soforun son uc haftasi: hafta ici 08-17 (yerel), son gun icerde. */
	private void attendance(Driver driver, long factory) {
		List<Object[]> events = new ArrayList<>();
		for (LocalDate day = lastDay.minusDays(21); !day.isAfter(lastDay); day = day.plusDays(1)) {
			if (day.getDayOfWeek().getValue() > DayOfWeek.FRIDAY.getValue()) {
				continue;
			}
			events.add(event(factory, driver, "in", day.atTime(4, 45).plusMinutes(random.nextInt(25))));
			if (day.isBefore(lastDay)) {
				events.add(event(factory, driver, "out", day.atTime(14, 0).plusMinutes(random.nextInt(45))));
			}
		}
		owner(() -> jdbc.batchUpdate("""
			insert into attendance_events (factory_id, user_id, kind, occurred_at, source, device_label, created_at,
				updated_at)
			values (?, ?, ?, ?, 'scan', 'Kapı tableti', ?, ?)
			""", events));
	}

	private static Object[] event(long factory, Driver driver, String kind, LocalDateTime at) {
		return new Object[] {factory, driver.id(), kind, at, at, at};
	}

	// ---- saat ve kapsam --------------------------------------------------------

	private static void at(LocalDateTime time) {
		Timestamps.useClock(Clock.fixed(time.toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
	}

	private static LocalDateTime now() {
		return Timestamps.now();
	}

	private void owner(Runnable work) {
		TenantContext.asOwner(company, work);
	}

	private <T> T company(java.util.function.Supplier<T> work) {
		return TenantContext.asOwner(company, work);
	}

}
