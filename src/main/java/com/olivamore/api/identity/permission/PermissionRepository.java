package com.olivamore.api.identity.permission;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface PermissionRepository extends JpaRepository<Permission, Long> {

	boolean existsByName(String name);

	List<Permission> findAllByOrderByNameAsc();

	List<Permission> findByNameIn(List<String> names);

	@Query("select p.name from Permission p order by p.id")
	List<String> allNames();

}
