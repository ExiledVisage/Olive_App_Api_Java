package com.olivamore.api.devdata;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Demo sirketinin calisanlari (docs/MULTI_TENANCY.md): e-postalar {@code <is>@<kisa ad>.test}, sifre {@code 123}.
 * Tek fabrikali sirkette 8 kisi (admin, iki operator, planlayici, uretim, depo, gida muhendisi, bekci); iki
 * fabrikalida 15: sirket geneli admin, genel mudur, muhendis, danisman ve iki fabrikada calisan planlayici, her
 * fabrikanin kendi operatorleri, uretim, depo ve bekcisi ({@code uretim.milas@...}). Admin ve genel mudur (admin
 * rolu) ile gida muhendisi ({@code factory.all}) butun fabrikalara girer.
 */
final class DemoStaff {

	/** Demo kullanicilarinin sifresi {@code 123}. */
	static final String PASSWORD_123 = "$2y$12$.1wjegORyxIF82qFmEsE7.rjgzakb4Lv3dY4FwMw0kNwQctzJWvFy";

	/**
	 * @param factories calistigi fabrikalarin sirasi (0 ilk fabrika); bos: butun fabrikalar (rolunden)
	 */
	record Person(long id, String key, String email, String name, String role, List<Integer> factories) {
	}

	/** Bir fabrikanin demo akisini yuruten ekip (e-postalar). */
	record Crew(String admin, String production, List<String> operators, String warehouse, String planner,
		String guard) {
	}

	/** Testlerin sirketinin (Olivamore) adlari: senaryolar bunlarla kayitli. */
	private static final List<String[]> ORIGINAL = List.of(
		new String[] {"admin", "Olivamore Admin", "admin"},
		new String[] {"operator1", "Operator One", "operator"},
		new String[] {"operator2", "Operator Two", "operator"},
		new String[] {"planner", "Production Planner", "planner"},
		new String[] {"uretim", "Üretim İşçisi", "production_operator"},
		new String[] {"depo", "Depo ve Sipariş", "warehouse_operator"},
		new String[] {"muhendis", "Gıda Mühendisi", "food_engineer"},
		new String[] {"bekci", "Kapı Görevlisi", "guard"});

	/** Adlarda "ü" yok (kullanici istegi, 2026-12-03). */
	private static final List<String> FIRST = List.of("Ahmet", "Mehmet", "Mustafa", "Ali", "Okan", "Hasan",
		"İbrahim", "Murat", "Emre", "Burak", "Serkan", "Volkan", "Cem", "Onur", "Kemal", "Yusuf", "Ayşe", "Fatma",
		"Zeynep", "Elif", "Emine", "Hatice", "Merve", "Selin", "Esra", "Ceren", "Derya", "Seda", "Özlem", "Sinem");
	private static final List<String> LAST = List.of("Yılmaz", "Kaya", "Demir", "Şahin", "Çelik", "Yıldız",
		"Yıldırım", "Avcı", "Aydın", "Özdemir", "Arslan", "Doğan", "Kılıç", "Aslan", "Çetin", "Kara", "Koç", "Kurt",
		"Özkan", "Şimşek", "Polat", "Erdoğan", "Sezer", "Karaca", "Tekin", "Acar", "Bulut", "Ateş", "Uçar", "Ekinci");

	private final JdbcTemplate jdbc;
	private final DemoCompanies.Profile profile;
	private final long companyId;
	private final Random random;
	private final Set<String> usedNames = new HashSet<>();
	private final List<Person> people = new ArrayList<>();

	DemoStaff(JdbcTemplate jdbc, DemoCompanies.Profile profile, long companyId) {
		this.jdbc = jdbc;
		this.profile = profile;
		this.companyId = companyId;
		this.random = new Random(profile.slug().hashCode());
	}

	/** Kullanicilar platform'a (sirketle), rolleri ve fabrikalari sirketin semasina. */
	List<Person> create() {
		if (profile.original()) {
			for (String[] row : ORIGINAL) {
				List<Integer> factories = row[2].equals("admin") || row[2].equals("food_engineer") ? List.of()
					: List.of(0);
				add(row[0], row[1], row[2], factories);
			}
			return people;
		}
		add("admin", name(), "admin", List.of());
		if (profile.multiFactory()) {
			add("gm", name(), "general_manager", List.of());
			add("muhendis", name(), "food_engineer", List.of());
			add("danisman", name(), "food_engineer", List.of());
			add("planner", name(), "planner", List.of(0, 1));
			for (int f = 0; f < profile.factories().size(); f++) {
				String site = "." + profile.factories().get(f).key();
				add("operator1" + site, name(), "operator", List.of(f));
				add("operator2" + site, name(), "operator", List.of(f));
				add("uretim" + site, name(), "production_operator", List.of(f));
				add("depo" + site, name(), "warehouse_operator", List.of(f));
				add("bekci" + site, name(), "guard", List.of(f));
			}
			return people;
		}
		add("operator1", name(), "operator", List.of(0));
		add("operator2", name(), "operator", List.of(0));
		add("planner", name(), "planner", List.of(0));
		add("uretim", name(), "production_operator", List.of(0));
		add("depo", name(), "warehouse_operator", List.of(0));
		add("muhendis", name(), "food_engineer", List.of());
		add("bekci", name(), "guard", List.of(0));
		return people;
	}

	/** Fabrikanin ({@code factory} sirasi) akis ekibi. */
	Crew crew(int factory) {
		String site = profile.multiFactory() ? "." + profile.factories().get(factory).key() : "";
		return new Crew(email("admin"), email("uretim" + site),
			List.of(email("uretim" + site), email("operator1" + site), email("operator2" + site)),
			email("depo" + site), email("planner"), email("bekci" + site));
	}

	List<Person> people() {
		return people;
	}

	Person person(String key) {
		return people.stream().filter(p -> p.key().equals(key)).findFirst()
			.orElseThrow(() -> new IllegalStateException("Demo calisani yok: " + key));
	}

	private String email(String key) {
		return key + "@" + profile.domain();
	}

	private void add(String key, String name, String role, List<Integer> factories) {
		String email = email(key);
		long id = jdbc.queryForObject("""
			insert into platform.users (company_id, name, email, password) values (?, ?, ?, ?) returning id
			""", Long.class, companyId, name, email, PASSWORD_123);
		jdbc.update("insert into user_roles (user_id, role_id) select ?, id from roles where name = ?", id, role);
		for (int factory : factories) {
			jdbc.update("insert into user_factories (user_id, factory_id) values (?, ?)", id, factory + 1L);
		}
		people.add(new Person(id, key, email, name, role, factories));
	}

	private String name() {
		while (true) {
			String name = FIRST.get(random.nextInt(FIRST.size())) + " " + LAST.get(random.nextInt(LAST.size()));
			if (usedNames.add(name)) {
				return name;
			}
		}
	}

}
