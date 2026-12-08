package com.olivamore.api.identity.role;

import com.olivamore.api.identity.permission.Permission;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity
@Table(name = "roles")
@Getter
@Setter
public class Role {

	public static final String ADMIN = "admin";

	/** Platform yoneticisi (docs/MULTI_TENANCY.md); sirketin roller tablosunda degil, yetki olarak verilir. */
	public static final String SUPER_ADMIN = "super_admin";

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false)
	private String name;

	/** Bu roldeki kisiye uygulama yalniz fabrikada iceriyken acilir (docs/ATTENDANCE.md, kapi kilidi). */
	@Column(name = "requires_gate", nullable = false)
	private boolean requiresGate;

	@Column(name = "created_at")
	private LocalDateTime createdAt;

	@Column(name = "updated_at")
	private LocalDateTime updatedAt;

	@ManyToMany
	@JoinTable(name = "role_permissions", joinColumns = @JoinColumn(name = "role_id"),
		inverseJoinColumns = @JoinColumn(name = "permission_id"))
	@Getter(AccessLevel.NONE)
	@Setter(AccessLevel.NONE)
	private Set<Permission> permissions = new LinkedHashSet<>();

	void replacePermissions(Collection<Permission> newPermissions) {
		permissions.clear();
		permissions.addAll(newPermissions);
	}

}
