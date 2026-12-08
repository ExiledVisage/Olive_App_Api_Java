package com.olivamore.api.attendance;

import com.olivamore.api.identity.CurrentUser;
import com.olivamore.api.identity.Permissions;
import com.olivamore.api.shared.tenant.TenantContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Kapi kilidi (docs/ATTENDANCE.md): rolu "kapida okutma gerekli" olan kisiye uygulama yalniz istegin fabrikasinda
 * iceriyken acilir. Giris okutulunca acilir, cikis okutulunca (ya da acik giris unutulmus sayilinca) kapanir. Admin,
 * sirkete girmis super admin ve okuyucu ({@code attendance.scan}) hic kilitlenmez; yoksa okutacak kimse kalmaz.
 */
@Service
class AttendanceGate {

	/**
	 * @param required kisi kilide tabi
	 * @param open     uygulama acik (kilide tabi degilse her zaman)
	 * @param since    iceride ise giris zamani
	 */
	record Status(boolean required, boolean open, Long factoryId, LocalDateTime since) {
	}

	static final String CLOSED = "Uygulamayı açmak için kapıda giriş kartınızı okutun.";

	private final JdbcClient jdbc;
	private final Attendance attendance;
	private volatile boolean enabled;

	AttendanceGate(JdbcClient jdbc, Attendance attendance,
		@Value("${olive.attendance.gate-enabled:true}") boolean enabled) {
		this.jdbc = jdbc;
		this.attendance = attendance;
		this.enabled = enabled;
	}

	/** Testler acip kapatir ({@code olive.attendance.gate-enabled} testlerde kapali). */
	void enable(boolean on) {
		enabled = on;
	}

	@Transactional(readOnly = true)
	Status status(CurrentUser user, Authentication authentication) {
		Long factory = TenantContext.factoryId().orElse(null);
		if (!enabled || user.superAdmin() || Permissions.granted(authentication, "attendance.scan")
			|| !requiresGate(user.id())) {
			return new Status(false, true, factory, null);
		}
		if (factory == null) {
			return new Status(true, false, null, null);
		}
		Optional<LocalDateTime> since = attendance.insideSince(user.id());
		return new Status(true, since.isPresent(), factory, since.orElse(null));
	}

	private boolean requiresGate(long userId) {
		return jdbc.sql("""
			select exists (select 1 from user_roles ur join roles r on r.id = ur.role_id
				where ur.user_id = :user and r.requires_gate)
			""").param("user", userId).query(Boolean.class).single();
	}

}
