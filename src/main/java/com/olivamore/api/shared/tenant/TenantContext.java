package com.olivamore.api.shared.tenant;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Islemin sirketi ve fabrikasi (docs/MULTI_TENANCY.md). Kapsam, veritabani baglantisi havuzdan alinirken uygulanir
 * ({@link TenantScopedDataSource}):
 * <ul>
 * <li><b>sistem</b> (kapsam yok): migration, giris, sirket listesi. Baglanti kendi kullanicisiyla, yalniz
 * {@code platform} semasini gorur.</li>
 * <li><b>sirket</b>: giris yapmis kullanicinin sirketi. Baglanti sirketin rolune ({@code company_x_app}) ve semasina
 * gecer; secili fabrika ({@code factoryId}) fabrikanin tablolarini suzer. {@code allFactories} sirketin butun
 * fabrikalarini gosterir (entegrasyon: toplam stok).</li>
 * <li><b>sirket sahibi</b> ({@link #asOwner}): demo veri ve bakim; sirketin semasi, tablolarin sahibi olarak (satir
 * guvenligi uygulanmaz).</li>
 * </ul>
 * Kapsam islem (transaction) baslamadan secilmeli: acik islemde kapsam degistirmek o islemin baglantisini degistirmez.
 */
public final class TenantContext {

	/** Sirket; sema ve rol kisa addan ({@code company_<slug>}, {@code company_<slug>_app}). */
	public record Company(long id, String slug, String name, boolean active) {

		public String schema() {
			return schemaOf(slug);
		}

		public String role() {
			return roleOf(slug);
		}

	}

	/**
	 * @param factoryId    bossa fabrika secilmemis (fabrikanin tablolari bos gorunur)
	 * @param allFactories sirketin butun fabrikalari
	 * @param owner        satir guvenligi olmadan (demo veri, bakim)
	 */
	record Scope(Company company, Long factoryId, boolean allFactories, boolean owner) {
	}

	private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

	/** {@link #open} oncesinde kapsam yoktu (sistem). */
	private static final Object NONE = new Object();

	private TenantContext() {
	}

	public static String schemaOf(String slug) {
		return "company_" + slug;
	}

	public static String roleOf(String slug) {
		return "company_" + slug + "_app";
	}

	/** Istegin sirketi. */
	public static Optional<Company> company() {
		Scope scope = CURRENT.get();
		return scope == null ? Optional.empty() : Optional.of(scope.company());
	}

	/** Secili fabrika. */
	public static Optional<Long> factoryId() {
		Scope scope = CURRENT.get();
		return scope == null ? Optional.empty() : Optional.ofNullable(scope.factoryId());
	}

	/** Isi sirkette, verilen fabrikada (bossa fabrikasiz) calistirir. */
	public static <T> T inCompany(Company company, Long factoryId, Supplier<T> work) {
		return within(new Scope(company, factoryId, false, false), work);
	}

	/** Isi sirketin butun fabrikalarini gorerek calistirir (sirket duzeyindeki isler). */
	public static <T> T allFactories(Company company, Supplier<T> work) {
		return within(new Scope(company, null, true, false), work);
	}

	/** Ayni sirkette, baska bir fabrikada (ornegin siparisin acilacagi fabrika). */
	public static <T> T withFactory(long factoryId, Supplier<T> work) {
		Company company = company().orElseThrow(() -> new IllegalStateException("Sirket kapsami yok"));
		return inCompany(company, factoryId, work);
	}

	/** Sirketin semasinda, tablolarin sahibi olarak (satir guvenligi yok): demo veri ve bakim. */
	public static <T> T asOwner(Company company, Supplier<T> work) {
		return within(new Scope(company, null, true, true), work);
	}

	public static void asOwner(Company company, Runnable work) {
		asOwner(company, () -> {
			work.run();
			return null;
		});
	}

	/** Isi sistem olarak (yalniz platform) calistirir. */
	public static <T> T system(Supplier<T> work) {
		return within(null, work);
	}

	/** Istek filtresi icin: kapsami acar; donen degerle {@link #restore} edilir. */
	public static Object open(Company company, Long factoryId, boolean allFactories) {
		Scope previous = CURRENT.get();
		CURRENT.set(new Scope(company, factoryId, allFactories, false));
		return previous == null ? NONE : previous;
	}

	/** {@link #open} oncesine doner. */
	public static void restore(Object previous) {
		if (previous == NONE) {
			CURRENT.remove();
		} else {
			CURRENT.set((Scope) previous);
		}
	}

	static Scope current() {
		return CURRENT.get();
	}

	private static <T> T within(Scope scope, Supplier<T> work) {
		Scope previous = CURRENT.get();
		if (scope == null) {
			CURRENT.remove();
		} else {
			CURRENT.set(scope);
		}
		try {
			return work.get();
		} finally {
			if (previous == null) {
				CURRENT.remove();
			} else {
				CURRENT.set(previous);
			}
		}
	}

}
