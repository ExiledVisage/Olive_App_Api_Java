package com.olivamore.api.shared.factory;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Islemin fabrikasi (docs/MULTI_TENANCY.md). Uc durum:
 * <ul>
 * <li><b>sistem</b> (kapsam yok): migration, demo veri, zamanlanmis senkron, giris yapilmamis istek. Veritabani
 * baglantisi kendi kullanicisiyla calisir, butun fabrikalarin verisini gorur.</li>
 * <li><b>fabrika</b>: giris yapmis kullanicinin sectigi fabrika ({@code X-Factory-Id}). Fabrikanin tablolari yalniz o
 * fabrikanin satirlarini gosterir, yeni satirlar o fabrikaya yazilir.</li>
 * <li><b>fabrikasiz kullanici</b>: giris yapmis ama fabrika secilmemis. Sirket duzeyindeki veri (kullanicilar,
 * katalog, entegrasyonlar) gorunur; fabrikanin tablolari bos gorunur.</li>
 * </ul>
 * Kapsam baglanti alinirken uygulanir ({@link FactoryScopedDataSource}): acik bir islem (transaction) icinde kapsam
 * degistirmek o islemin baglantisini degistirmez; kapsam islem baslamadan once secilmelidir.
 */
public final class FactoryContext {

	/** @param factoryId bossa fabrikasiz kullanici */
	record Scope(Long factoryId) {
	}

	private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

	/** {@link #open} oncesinde kapsam yoktu (sistem). */
	private static final Object NONE = new Object();

	private FactoryContext() {
	}

	/** Secili fabrika (fabrika kapsaminda). */
	public static Optional<Long> factoryId() {
		Scope scope = CURRENT.get();
		return scope == null ? Optional.empty() : Optional.ofNullable(scope.factoryId());
	}

	/** Isi verilen fabrikada calistirir ({@code factoryId} bossa fabrikasiz kullanici olarak). */
	public static <T> T call(Long factoryId, Supplier<T> work) {
		return within(new Scope(factoryId), work);
	}

	/** Isi verilen fabrikada calistirir. */
	public static void run(Long factoryId, Runnable work) {
		call(factoryId, () -> {
			work.run();
			return null;
		});
	}

	/** Isi sistem olarak (butun fabrikalar) calistirir: sirket duzeyinde toplamlar, entegrasyon isleri. */
	public static <T> T system(Supplier<T> work) {
		return within(null, work);
	}

	/** Istek filtresi icin: kapsami acar; donen degerle {@link #restore} edilir. */
	public static Object open(Long factoryId) {
		Scope previous = CURRENT.get();
		CURRENT.set(new Scope(factoryId));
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
