package com.olivamore.api.platform;

import com.olivamore.api.shared.tenant.TenantContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Super adminin denetim kaydi ({@code platform.audit_log}): platform islemleri ve sirketin icindeyken yaptigi her
 * degisiklik. Sistem olarak yazilir; sirket rollerine kapali.
 */
@Component
class AuditLog {

	static final String COMPANY_CREATE = "company.create";
	static final String COMPANY_UPDATE = "company.update";
	static final String COMPANY_ADMIN = "company.admin";
	static final String COMPANY_ENTER = "company.enter";
	static final String COMPANY_EXIT = "company.exit";
	static final String FACTORY_KIND = "factory_kind";
	/** Sirketin icindeyken degisiklik: yontem, yol ve cevap kodu. */
	static final String REQUEST = "request";

	private static final int MAX_DETAIL = 1000;
	static final int MAX_LIMIT = 500;

	record Entry(long id, long userId, String userName, Long companyId, String companyName, String action,
		String detail, LocalDateTime createdAt) {
	}

	private final JdbcClient jdbc;

	AuditLog(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	void write(long userId, Long companyId, String action, String detail) {
		String text = detail == null || detail.length() <= MAX_DETAIL ? detail : detail.substring(0, MAX_DETAIL);
		TenantContext.system(() -> jdbc.sql("""
			insert into platform.audit_log (user_id, company_id, action, detail, created_at)
			values (:user, :company, :action, :detail, now() at time zone 'UTC')
			""").param("user", userId).param("company", companyId).param("action", action).param("detail", text)
			.update());
	}

	/** En yeni once; {@code companyId} verilirse yalniz o sirket. */
	List<Entry> latest(Long companyId, int limit) {
		return TenantContext.system(() -> jdbc.sql("""
			select a.id, a.user_id, u.name as user_name, a.company_id, c.name as company_name, a.action, a.detail,
				a.created_at
			from platform.audit_log a
				join platform.users u on u.id = a.user_id
				left join platform.companies c on c.id = a.company_id
			where cast(:company as bigint) is null or a.company_id = :company
			order by a.id desc limit :limit
			""").param("company", companyId).param("limit", Math.clamp(limit, 1, MAX_LIMIT)).query(Entry.class)
			.list());
	}

}
