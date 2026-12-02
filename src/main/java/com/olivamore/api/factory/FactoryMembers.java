package com.olivamore.api.factory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;

/**
 * Kisi bu fabrikada calisiyor mu (docs/MULTI_TENANCY.md): fabrika aktif ve kisi ya fabrikaya atanmis
 * ({@code user_factories}) ya da butun fabrikalara erisimi var ({@code factory.all} izni, admin rolu). Diger
 * modullerin (yoklama) giris yapan kullanicidan baska biri icin sordugu soru.
 */
@Component
public class FactoryMembers {

	private final JdbcClient jdbc;

	FactoryMembers(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public boolean worksAt(long userId, long factoryId) {
		return jdbc.sql("select exists (select 1 from users u where u.id = :user and " + MEMBER + ")")
			.param("factory", factoryId).param("user", userId).param("all", FactoryAccess.ALL)
			.query(Boolean.class).single();
	}

	/** Fabrikada calisanlar (sirketin kullanicilari arasindan). */
	public Set<Long> membersOf(long factoryId) {
		return new HashSet<>(jdbc.sql("select u.id from users u where " + MEMBER).param("factory", factoryId)
			.param("all", FactoryAccess.ALL).query(Long.class).list());
	}

	/** {@code u} kullanicisi {@code :factory}'de calisir. */
	private static final String MEMBER = """
		exists (select 1 from factories f where f.id = :factory and f.is_active) and (
			exists (select 1 from user_factories uf where uf.user_id = u.id and uf.factory_id = :factory)
			or exists (select 1 from user_roles ur join roles r on r.id = ur.role_id
				where ur.user_id = u.id and r.name = 'admin')
			or exists (select 1 from user_roles ur join role_permissions rp on rp.role_id = ur.role_id
				join permissions p on p.id = rp.permission_id where ur.user_id = u.id and p.name = :all)
			or exists (select 1 from user_permissions up join permissions p on p.id = up.permission_id
				where up.user_id = u.id and p.name = :all))
		""";

}
