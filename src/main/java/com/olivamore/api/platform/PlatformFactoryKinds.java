package com.olivamore.api.platform;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.tenant.TenantContext;
import com.olivamore.api.shared.time.Timestamps;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Fabrika turleri ve menu presetleri (docs/FACTORY_NETWORK.md 1): butun sirketlerde ortak, yalniz super admin
 * degistirir. Platform tablolari sistem olarak yazilir; degisiklik var olan fabrikalarin menu listesine dokunmaz
 * (fabrikada "presete don" ile uygulanir). Her degisiklik denetim kaydina yazilir.
 */
@Service
class PlatformFactoryKinds {

	private static final Pattern KEY = Pattern.compile("[a-z][a-z0-9_]{1,49}");
	private static final int MAX_NAME = 255;

	record Menu(String key, String name, String section, int position) {
	}

	record Kind(String key, String name, int position, List<String> menuKeys) {
	}

	/** Yeni tur: anahtar degismez. */
	record CreateRequest(String key, String name, List<String> menuKeys) {
	}

	/** Verilmeyen alan degismez; {@code menuKeys} verilirse presetin tamami olur. */
	record UpdateRequest(String name, List<String> menuKeys) {
	}

	private record KindRow(String key, String name, int position) {
	}

	private record Link(String kindKey, String menuKey) {
	}

	private final JdbcClient jdbc;
	private final TransactionTemplate transaction;
	private final AuditLog audit;

	PlatformFactoryKinds(JdbcClient jdbc, TransactionTemplate transaction, AuditLog audit) {
		this.jdbc = jdbc;
		this.transaction = transaction;
		this.audit = audit;
	}

	List<Menu> menus() {
		return TenantContext.system(() -> jdbc.sql(
			"select key, name, section, position from platform.app_menus order by position, key")
			.query(Menu.class).list());
	}

	List<Kind> kinds() {
		return TenantContext.system(() -> {
			Map<String, List<String>> menus = jdbc.sql("""
				select l.kind_key, l.menu_key from platform.factory_kind_menus l
				join platform.app_menus m on m.key = l.menu_key order by m.position, m.key
				""").query(Link.class).list().stream().collect(Collectors.groupingBy(Link::kindKey,
				Collectors.mapping(Link::menuKey, Collectors.toList())));
			return jdbc.sql("select key, name, position from platform.factory_kinds order by position, key")
				.query(KindRow.class).list().stream()
				.map(row -> new Kind(row.key(), row.name(), row.position(), menus.getOrDefault(row.key(), List.of())))
				.toList();
		});
	}

	Kind get(String key) {
		return kinds().stream().filter(kind -> kind.key().equals(key)).findFirst()
			.orElseThrow(() -> new ModelNotFoundException("FactoryKind", key));
	}

	Kind create(CurrentUser actor, CreateRequest request) {
		ValidationErrors errors = new ValidationErrors();
		String key = request.key() == null ? "" : request.key().strip();
		if (key.isEmpty()) {
			errors.add("key", MessageKeys.REQUIRED);
		} else if (!KEY.matcher(key).matches()) {
			errors.add("key", MessageKeys.IN);
		} else if (exists(key)) {
			errors.add("key", MessageKeys.UNIQUE);
		}
		String name = name(request.name(), null, errors);
		Set<String> menus = menuKeys(request.menuKeys(), errors);
		errors.throwIfAny();
		TenantContext.system(() -> transaction.execute(status -> {
			LocalDateTime now = Timestamps.now();
			int position = jdbc.sql("select coalesce(max(position), 0) + 1 from platform.factory_kinds")
				.query(Integer.class).single();
			jdbc.sql("""
				insert into platform.factory_kinds (key, name, position, created_at, updated_at)
				values (:key, :name, :position, :now, :now)
				""").param("key", key).param("name", name).param("position", position).param("now", now).update();
			replaceMenus(key, menus);
			return null;
		}));
		audit.write(actor.id(), null, AuditLog.FACTORY_KIND, "create " + key + " menus=" + menus);
		return get(key);
	}

	Kind update(CurrentUser actor, String key, UpdateRequest request) {
		Kind current = get(key);
		ValidationErrors errors = new ValidationErrors();
		String name = request.name() == null ? current.name() : name(request.name(), key, errors);
		Set<String> menus = request.menuKeys() == null ? null : menuKeys(request.menuKeys(), errors);
		errors.throwIfAny();
		TenantContext.system(() -> transaction.execute(status -> {
			jdbc.sql("update platform.factory_kinds set name = :name, updated_at = :now where key = :key")
				.param("name", name).param("now", Timestamps.now()).param("key", key).update();
			if (menus != null) {
				replaceMenus(key, menus);
			}
			return null;
		}));
		audit.write(actor.id(), null, AuditLog.FACTORY_KIND, "update " + key + " name=" + name
			+ (menus == null ? "" : " menus=" + menus));
		return get(key);
	}

	private void replaceMenus(String key, Set<String> menus) {
		jdbc.sql("delete from platform.factory_kind_menus where kind_key = :key").param("key", key).update();
		for (String menu : menus) {
			jdbc.sql("insert into platform.factory_kind_menus (kind_key, menu_key) values (:kind, :menu)")
				.param("kind", key).param("menu", menu).update();
		}
	}

	private boolean exists(String key) {
		return TenantContext.system(() -> jdbc.sql("select exists (select 1 from platform.factory_kinds where key = :key)")
			.param("key", key).query(Boolean.class).single());
	}

	private String name(String value, String exceptKey, ValidationErrors errors) {
		String name = value == null ? "" : value.strip();
		if (name.isEmpty()) {
			errors.add("name", MessageKeys.REQUIRED);
			return null;
		}
		if (name.length() > MAX_NAME) {
			errors.add("name", MessageKeys.SIZE_MAX, "max", MAX_NAME);
		}
		boolean taken = TenantContext.system(() -> jdbc.sql("""
			select exists (select 1 from platform.factory_kinds where name = :name
				and (cast(:except as text) is null or key <> :except))
			""").param("name", name).param("except", exceptKey).query(Boolean.class).single());
		if (taken) {
			errors.add("name", MessageKeys.UNIQUE);
		}
		return name;
	}

	/** Bilinen menu anahtarlari (tekrar edenler bir kez). */
	private Set<String> menuKeys(List<String> keys, ValidationErrors errors) {
		if (keys == null) {
			errors.add("menu_keys", MessageKeys.REQUIRED);
			return Set.of();
		}
		Set<String> known = menus().stream().map(Menu::key).collect(Collectors.toSet());
		Set<String> menus = new LinkedHashSet<>();
		for (String key : keys) {
			if (key == null || !known.contains(key)) {
				errors.add("menu_keys", MessageKeys.EXISTS);
				break;
			}
			menus.add(key);
		}
		return menus;
	}

}
