package com.olivamore.api.support;

import com.olivamore.api.devdata.DemoDataSeeder;
import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;

/**
 * Servisi istek disinda dogrudan cagiran testler icin sirket kapsami (docs/MULTI_TENANCY.md): demo sirketi
 * (Olivamore) ve Merkez fabrikasi.
 */
public final class Tenants {

	private Tenants() {
	}

	public static TenantContext.Company main(CompanyDirectory companies) {
		return companies.findBySlug(DemoDataSeeder.COMPANY_SLUG).orElseThrow();
	}

	/** Isi demo sirketinin Merkez fabrikasinda calistirir. */
	public static void inMainFactory(CompanyDirectory companies, Runnable work) {
		TenantContext.inCompany(main(companies), ApiClient.MAIN_FACTORY, () -> {
			work.run();
			return null;
		});
	}

}
