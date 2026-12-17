package com.olivamore.api.factory;

import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Fabrikanin turleri ve menuleri (docs/FACTORY_NETWORK.md 1). Turler ve presetleri platformda (yalniz super admin
 * yazar). Turu olmayan fabrika butun menuleri gorur; turu olan fabrikada {@code factory_menus}'teki menuler
 * gorunur. Tur degisince ya da "presete don" ile liste turlerin presetlerinin birlesimi olur; super admin tek tek
 * degistirebilir. Gizleme yalniz menu: API kapanmaz, izinler ayrica gecerli.
 */
@Service
class FactoryMenus {

	static final String NO_KINDS = "Önce fabrikanın türünü seçin; türü olmayan fabrika bütün menüleri görür.";

	record KindRef(String key, String name) {
	}

	/**
	 * @param menuKeys       gorunen menuler; {@code null} ise hepsi (turu yok)
	 * @param presetMenuKeys turlerin presetlerinin birlesimi; turu yoksa {@code null}
	 */
	record Setup(long factoryId, List<KindRef> kinds, List<String> menuKeys, List<String> presetMenuKeys,
		boolean matchesPreset) {
	}

	record KindsRequest(List<String> kindKeys) {
	}

	record MenusRequest(List<String> menuKeys) {
	}

	private record Assigned(long factoryId, String key, String name) {
	}

	private record Enabled(long factoryId, String menuKey) {
	}

	private final JdbcClient jdbc;

	FactoryMenus(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Fabrikalarin turleri (ad sirasiyla). */
	@Transactional(readOnly = true)
	Map<Long, List<KindRef>> kinds(Collection<Long> factoryIds) {
		if (factoryIds.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql("""
			select a.factory_id, k.key, k.name from factory_kind_assignments a
			join platform.factory_kinds k on k.key = a.kind_key
			where a.factory_id in (:ids) order by k.position, k.key
			""").param("ids", factoryIds).query(Assigned.class).list().stream()
			.collect(Collectors.groupingBy(Assigned::factoryId,
				Collectors.mapping(row -> new KindRef(row.key(), row.name()), Collectors.toList())));
	}

	/** Gorunen menuler; turu olmayan fabrika anahtarda yok (hepsi gorunur). */
	@Transactional(readOnly = true)
	Map<Long, List<String>> visibleMenus(Collection<Long> factoryIds) {
		Map<Long, List<KindRef>> kinds = kinds(factoryIds);
		if (kinds.isEmpty()) {
			return Map.of();
		}
		Map<Long, List<String>> menus = jdbc.sql("""
			select f.factory_id, f.menu_key from factory_menus f
			join platform.app_menus m on m.key = f.menu_key
			where f.factory_id in (:ids) order by m.position, m.key
			""").param("ids", kinds.keySet()).query(Enabled.class).list().stream()
			.collect(Collectors.groupingBy(Enabled::factoryId,
				Collectors.mapping(Enabled::menuKey, Collectors.toList())));
		return kinds.keySet().stream().collect(Collectors.toMap(id -> id, id -> menus.getOrDefault(id, List.of())));
	}

	@Transactional(readOnly = true)
	Setup setup(long factoryId) {
		assertFactory(factoryId);
		List<KindRef> kinds = kinds(List.of(factoryId)).getOrDefault(factoryId, List.of());
		if (kinds.isEmpty()) {
			return new Setup(factoryId, kinds, null, null, true);
		}
		List<String> menus = visibleMenus(List.of(factoryId)).getOrDefault(factoryId, List.of());
		List<String> preset = preset(kinds.stream().map(KindRef::key).toList());
		return new Setup(factoryId, kinds, menus, preset, Set.copyOf(menus).equals(Set.copyOf(preset)));
	}

	/** Turler verilen kume olur; menuler turlerin presetine doner (bos kume: butun menuler). */
	@Transactional
	Setup replaceKinds(long factoryId, KindsRequest request) {
		assertFactory(factoryId);
		ValidationErrors errors = new ValidationErrors();
		if (request.kindKeys() == null) {
			errors.add("kind_keys", MessageKeys.REQUIRED);
			errors.throwIfAny();
		}
		Set<String> keys = new LinkedHashSet<>(request.kindKeys());
		Set<String> known = Set.copyOf(jdbc.sql("select key from platform.factory_kinds").query(String.class).list());
		if (keys.stream().anyMatch(key -> key == null || !known.contains(key))) {
			errors.add("kind_keys", MessageKeys.EXISTS);
		}
		errors.throwIfAny();
		jdbc.sql("delete from factory_kind_assignments where factory_id = :id").param("id", factoryId).update();
		for (String key : keys) {
			jdbc.sql("insert into factory_kind_assignments (factory_id, kind_key) values (:id, :key)")
				.param("id", factoryId).param("key", key).update();
		}
		writeMenus(factoryId, keys.isEmpty() ? List.of() : preset(List.copyOf(keys)));
		return setup(factoryId);
	}

	/** Turu olan fabrikanin menuleri verilen kume olur. */
	@Transactional
	Setup replaceMenus(long factoryId, MenusRequest request) {
		Setup current = setup(factoryId);
		if (current.kinds().isEmpty()) {
			throw new BusinessRuleException(NO_KINDS);
		}
		ValidationErrors errors = new ValidationErrors();
		if (request.menuKeys() == null) {
			errors.add("menu_keys", MessageKeys.REQUIRED);
			errors.throwIfAny();
		}
		Set<String> keys = new LinkedHashSet<>(request.menuKeys());
		Set<String> known = Set.copyOf(jdbc.sql("select key from platform.app_menus").query(String.class).list());
		if (keys.stream().anyMatch(key -> key == null || !known.contains(key))) {
			errors.add("menu_keys", MessageKeys.EXISTS);
		}
		errors.throwIfAny();
		writeMenus(factoryId, List.copyOf(keys));
		return setup(factoryId);
	}

	/** Menuler turlerin bugunku presetine doner. */
	@Transactional
	Setup resetMenus(long factoryId) {
		Setup current = setup(factoryId);
		if (current.kinds().isEmpty()) {
			throw new BusinessRuleException(NO_KINDS);
		}
		writeMenus(factoryId, current.presetMenuKeys());
		return setup(factoryId);
	}

	/** Turlerin presetlerinin birlesimi, menu sirasiyla. */
	private List<String> preset(List<String> kindKeys) {
		return jdbc.sql("""
			select m.key from platform.app_menus m where exists (select 1 from platform.factory_kind_menus l
				where l.menu_key = m.key and l.kind_key in (:kinds))
			order by m.position, m.key
			""").param("kinds", kindKeys).query(String.class).list();
	}

	private void writeMenus(long factoryId, List<String> menuKeys) {
		jdbc.sql("delete from factory_menus where factory_id = :id").param("id", factoryId).update();
		for (String key : menuKeys) {
			jdbc.sql("insert into factory_menus (factory_id, menu_key) values (:id, :key)")
				.param("id", factoryId).param("key", key).update();
		}
	}

	private void assertFactory(long factoryId) {
		boolean exists = jdbc.sql("select exists (select 1 from factories where id = :id)").param("id", factoryId)
			.query(Boolean.class).single();
		if (!exists) {
			throw new ModelNotFoundException("Factory", factoryId);
		}
	}

}
