package com.olivamore.api.shared.tenant;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sirketler ({@code platform.companies}); her istekte okundugu icin bellekte tutulur. Sirket acilinca ya da durumu
 * degisince {@link #evict} cagrilir. Sorgular sistem olarak calisir (platform'un sahibi butun sirketleri gorur).
 */
@Component
public class CompanyDirectory {

	private final JdbcClient jdbc;
	private final Map<Long, TenantContext.Company> byId = new ConcurrentHashMap<>();

	CompanyDirectory(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<TenantContext.Company> find(long id) {
		TenantContext.Company cached = byId.get(id);
		if (cached != null) {
			return Optional.of(cached);
		}
		Optional<TenantContext.Company> company = TenantContext.system(() -> jdbc.sql(
			"select id, slug, name, is_active as active from platform.companies where id = :id")
			.param("id", id).query(TenantContext.Company.class).optional());
		company.ifPresent(c -> byId.put(c.id(), c));
		return company;
	}

	public Optional<TenantContext.Company> findBySlug(String slug) {
		return TenantContext.system(() -> jdbc.sql(
			"select id, slug, name, is_active as active from platform.companies where slug = :slug")
			.param("slug", slug).query(TenantContext.Company.class).optional());
	}

	/** Butun sirketler (pasifler dahil), id sirasiyla. */
	public List<TenantContext.Company> all() {
		return TenantContext.system(() -> jdbc.sql(
			"select id, slug, name, is_active as active from platform.companies order by id")
			.query(TenantContext.Company.class).list());
	}

	public List<TenantContext.Company> active() {
		return all().stream().filter(TenantContext.Company::active).toList();
	}

	public void evict() {
		byId.clear();
	}

}
