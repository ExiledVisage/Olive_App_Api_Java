package com.olivamore.api.factory;

import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Fabrikalar ve kullanicinin fabrikalari. Kullanici {@code user_factories}'teki fabrikalara girer; butun
 * fabrikalara erisimi olan ({@code factory.all} izni ya da admin rolu) sirketin her aktif fabrikasina girer.
 * Pasif fabrikaya kimse girmez.
 */
@Service
class Factories {

	/**
	 * @param userCount fabrikaya atanmis kullanici sayisi
	 * @param kinds     fabrikanin turleri (docs/FACTORY_NETWORK.md 1)
	 */
	record Factory(long id, String name, String code, boolean isActive, int userCount,
		LocalDateTime createdAt, List<FactoryMenus.KindRef> kinds, BigDecimal latitude, BigDecimal longitude) {
	}

	/** Sirket geneli: sirketin adi ve butun fabrikalari, haritadaki yerleriyle. */
	record Company(String name, List<Factory> factories) {
	}

	/**
	 * Kullanicinin girebildigi fabrika (secim ekrani).
	 *
	 * @param menuKeys fabrikada gorunen menuler; {@code null} ise hepsi (turu yok)
	 */
	record Choice(long id, String name, String code, List<FactoryMenus.KindRef> kinds, List<String> menuKeys) {
	}

	private record FactoryRow(long id, String name, String code, boolean isActive, int userCount,
		LocalDateTime createdAt, BigDecimal latitude, BigDecimal longitude) {
	}

	private record ChoiceRow(long id, String name, String code) {
	}

	/** Enlem ve boylam ikisi birlikte verilir; ikisi de bos gelirse yer silinir. */
	record SaveRequest(String name, String code, Boolean isActive, BigDecimal latitude, BigDecimal longitude) {
	}

	record UserFactoriesRequest(List<Long> factoryIds) {
	}

	private static final int MAX_NAME = 255;
	private static final int MAX_CODE = 20;

	private static final String SELECT = """
		select f.id, f.name, f.code, f.is_active,
			(select count(*) from user_factories u where u.factory_id = f.id) as user_count, f.created_at,
			f.latitude, f.longitude
		from factories f
		""";

	private final JdbcClient jdbc;
	private final FactoryMenus menus;

	Factories(JdbcClient jdbc, FactoryMenus menus) {
		this.jdbc = jdbc;
		this.menus = menus;
	}

	/** Girebildigi aktif fabrikalar, ada gore. */
	@Transactional(readOnly = true)
	List<Choice> choices(long userId, boolean allAccess) {
		List<ChoiceRow> rows = choiceRows(userId, allAccess);
		List<Long> ids = rows.stream().map(ChoiceRow::id).toList();
		Map<Long, List<FactoryMenus.KindRef>> kinds = menus.kinds(ids);
		Map<Long, List<String>> visible = menus.visibleMenus(ids);
		return rows.stream().map(row -> new Choice(row.id(), row.name(), row.code(),
			kinds.getOrDefault(row.id(), List.of()), visible.get(row.id()))).toList();
	}

	/** Girebildigi aktif fabrikalarin id'leri (fabrika suzgeci; turler ve menuler olmadan). */
	@Transactional(readOnly = true)
	List<Long> enterable(long userId, boolean allAccess) {
		return choiceRows(userId, allAccess).stream().map(ChoiceRow::id).toList();
	}

	private List<ChoiceRow> choiceRows(long userId, boolean allAccess) {
		return jdbc.sql("""
			select f.id, f.name, f.code from factories f
			where f.is_active and (:all or exists (
				select 1 from user_factories u where u.factory_id = f.id and u.user_id = :user))
			order by f.name, f.id
			""").param("all", allAccess).param("user", userId).query(ChoiceRow.class).list();
	}

	/** Bu aktif fabrikaya girebilir mi. */
	@Transactional(readOnly = true)
	boolean canEnter(long userId, long factoryId, boolean allAccess) {
		return jdbc.sql("""
			select exists (select 1 from factories f where f.id = :factory and f.is_active and (:all or exists (
				select 1 from user_factories u where u.factory_id = f.id and u.user_id = :user)))
			""").param("factory", factoryId).param("all", allAccess).param("user", userId).query(Boolean.class)
			.single();
	}

	@Transactional(readOnly = true)
	List<Factory> all() {
		return withKinds(jdbc.sql(SELECT + " order by f.name, f.id").query(FactoryRow.class).list());
	}

	@Transactional(readOnly = true)
	Factory get(long id) {
		FactoryRow row = jdbc.sql(SELECT + " where f.id = :id").param("id", id).query(FactoryRow.class).optional()
			.orElseThrow(() -> new ModelNotFoundException("Factory", id));
		return withKinds(List.of(row)).getFirst();
	}

	private List<Factory> withKinds(List<FactoryRow> rows) {
		Map<Long, List<FactoryMenus.KindRef>> kinds = menus.kinds(rows.stream().map(FactoryRow::id).toList());
		return rows.stream().map(row -> new Factory(row.id(), row.name(), row.code(), row.isActive(),
			row.userCount(), row.createdAt(), kinds.getOrDefault(row.id(), List.of()), row.latitude(),
			row.longitude())).toList();
	}

	/** Yeni fabrika istegin sirketinin semasina acilir. */
	@Transactional
	Factory create(SaveRequest request) {
		ValidationErrors errors = new ValidationErrors();
		String name = text(request.name(), "name", MAX_NAME, errors);
		String code = code(request.code(), null, errors);
		Place place = place(request, null, errors);
		errors.throwIfAny();
		LocalDateTime now = Timestamps.now();
		long id = jdbc.sql("""
			insert into factories (name, code, is_active, latitude, longitude, created_at, updated_at)
			values (:name, :code, :active, :lat, :lon, :now, :now) returning id
			""").param("name", name).param("code", code).param("lat", place.latitude()).param("lon", place.longitude())
			.param("active", request.isActive() == null || request.isActive()).param("now", now)
			.query(Long.class).single();
		return get(id);
	}

	/** Verilmeyen alan degismez. */
	@Transactional
	Factory update(long id, SaveRequest request) {
		Factory current = get(id);
		ValidationErrors errors = new ValidationErrors();
		String name = request.name() == null ? current.name() : text(request.name(), "name", MAX_NAME, errors);
		String code = request.code() == null ? current.code() : code(request.code(), id, errors);
		Place place = place(request, current, errors);
		errors.throwIfAny();
		jdbc.sql("""
			update factories set name = :name, code = :code, is_active = :active, latitude = :lat, longitude = :lon,
				updated_at = :now where id = :id
			""").param("name", name).param("code", code).param("lat", place.latitude()).param("lon", place.longitude())
			.param("active", request.isActive() == null ? current.isActive() : request.isActive())
			.param("now", Timestamps.now()).param("id", id).update();
		return get(id);
	}

	/** Sirketin adi ve butun fabrikalari, pasifler de (sirket geneli). */
	@Transactional(readOnly = true)
	Company company(String name) {
		return new Company(name, all());
	}

	private record Place(BigDecimal latitude, BigDecimal longitude) {
	}

	/** Guncellemede ikisi de verilmezse yer degismez. */
	private static Place place(SaveRequest request, Factory current, ValidationErrors errors) {
		BigDecimal lat = request.latitude();
		BigDecimal lon = request.longitude();
		if (lat == null && lon == null) {
			return current == null ? new Place(null, null) : new Place(current.latitude(), current.longitude());
		}
		if (lat == null || lon == null) {
			errors.add(lat == null ? "latitude" : "longitude", "Enlem ve boylam birlikte girilmeli.");
		} else if (lat.abs().compareTo(BigDecimal.valueOf(90)) > 0 || lon.abs().compareTo(BigDecimal.valueOf(180)) > 0) {
			errors.add("latitude", "Geçersiz konum.");
		}
		return new Place(lat, lon);
	}

	/** Kullanicinin fabrikalari (id sirasiyla). */
	@Transactional(readOnly = true)
	List<Long> userFactories(long userId) {
		assertUser(userId);
		return jdbc.sql("select factory_id from user_factories where user_id = :user order by factory_id")
			.param("user", userId).query(Long.class).list();
	}

	/** Kullanicinin fabrikalari verilen kume olur. */
	@Transactional
	List<Long> replaceUserFactories(long userId, UserFactoriesRequest request) {
		assertUser(userId);
		ValidationErrors errors = new ValidationErrors();
		if (request.factoryIds() == null) {
			errors.add("factory_ids", MessageKeys.REQUIRED);
			errors.throwIfAny();
		}
		Set<Long> ids = new LinkedHashSet<>(request.factoryIds());
		for (Long id : ids) {
			if (id == null || !exists(id)) {
				errors.add("factory_ids", MessageKeys.EXISTS);
				break;
			}
		}
		errors.throwIfAny();
		jdbc.sql("delete from user_factories where user_id = :user").param("user", userId).update();
		for (long id : ids) {
			jdbc.sql("insert into user_factories (user_id, factory_id) values (:user, :factory)")
				.param("user", userId).param("factory", id).update();
		}
		return userFactories(userId);
	}

	private boolean exists(long factoryId) {
		return jdbc.sql("select exists (select 1 from factories where id = :id)").param("id", factoryId)
			.query(Boolean.class).single();
	}

	private void assertUser(long userId) {
		boolean exists = jdbc.sql("select exists (select 1 from users where id = :id)").param("id", userId)
			.query(Boolean.class).single();
		if (!exists) {
			throw new ModelNotFoundException("User", userId);
		}
	}

	private static String text(String value, String field, int max, ValidationErrors errors) {
		String text = value == null ? "" : value.strip();
		if (text.isEmpty()) {
			errors.add(field, MessageKeys.REQUIRED);
			return null;
		}
		if (text.length() > max) {
			errors.add(field, MessageKeys.SIZE_MAX, "max", max);
		}
		return text;
	}

	/** Kisa kod buyuk harfle saklanir; tekil. */
	private String code(String value, Long exceptId, ValidationErrors errors) {
		String code = text(value, "code", MAX_CODE, errors);
		if (code == null) {
			return null;
		}
		code = code.toUpperCase(Locale.ROOT);
		boolean taken = jdbc.sql("""
			select exists (select 1 from factories where code = :code
				and (cast(:except as bigint) is null or id <> :except))
			""").param("code", code).param("except", exceptId).query(Boolean.class).single();
		if (taken) {
			errors.add("code", MessageKeys.UNIQUE);
		}
		return code;
	}

}
