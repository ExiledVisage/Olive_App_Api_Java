package com.olivamore.api.identity;

import com.olivamore.api.identity.security.Assignments;
import com.olivamore.api.identity.role.Role;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Kodun icinden izin kontrolu: admin rolu her izne sahip, digerleri izne dogrudan ya da rol uzerinden sahip olur.
 * Rota seviyesinde ayrilamayan (ayni endpointten gecen) yetkiler icin. Sirkete girmis super admin o sirketin admini
 * sayilir (rolu sirketin semasinda kayitli degil, docs/MULTI_TENANCY.md).
 */
@Component
public class Permissions {

	private final Assignments assignments;

	Permissions(Assignments assignments) {
		this.assignments = assignments;
	}

	/** Istegin dogrulanmis yetkilerinden (veritabanina gitmeden): admin rolu ya da izin. */
	public static boolean granted(Authentication authentication, String permission) {
		String admin = "ROLE_" + Role.ADMIN;
		return authentication != null && authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
			.anyMatch(a -> permission.equals(a) || admin.equals(a));
	}

	public boolean can(CurrentUser user, String permission) {
		if (user == null) {
			return false;
		}
		if (user.acting()) {
			return true;
		}
		if (assignments.hasAnyRole(user.id(), List.of(Role.ADMIN))) {
			return true;
		}
		return assignments.permissionNames(user.id()).contains(permission);
	}

}
