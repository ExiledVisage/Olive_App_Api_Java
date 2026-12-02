package com.olivamore.api.identity.user;

import com.olivamore.api.identity.permission.PermissionRepository;
import com.olivamore.api.identity.role.Role;
import com.olivamore.api.identity.security.Assignments;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class UserResponses {

	private final Assignments assignments;
	private final PermissionRepository permissions;

	UserResponses(Assignments assignments, PermissionRepository permissions) {
		this.assignments = assignments;
		this.permissions = permissions;
	}

	public UserResponse of(User user) {
		return new UserResponse(user.getId(), user.getName(), user.getEmail(), assignments.roleNames(user.getId()),
			assignments.permissionNames(user.getId()), user.getCreatedAt());
	}

	/**
	 * Super admin (docs/MULTI_TENANCY.md): sirkete girmisse o sirketin admini gibi butun izinler (istegin sirketinin
	 * semasindan), girmemisse sirket izni yok.
	 */
	public UserResponse superAdmin(User user, boolean acting) {
		return new UserResponse(user.getId(), user.getName(), user.getEmail(),
			acting ? List.of(Role.SUPER_ADMIN, Role.ADMIN) : List.of(Role.SUPER_ADMIN),
			acting ? permissions.allNames() : List.of(), user.getCreatedAt());
	}

	public RawUserResponse raw(User user) {
		return new RawUserResponse(user.getId(), user.getName(), user.getEmail(), user.getEmailVerifiedAt(),
			user.getCreatedAt(), user.getUpdatedAt());
	}

}
