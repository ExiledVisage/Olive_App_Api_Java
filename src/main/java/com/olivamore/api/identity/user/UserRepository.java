package com.olivamore.api.identity.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

	/**
	 * E-posta butun sistemde tekil; sirket rolu obur sirketlerin kullanicilarini goremez, denetim platform'daki
	 * fonksiyonla (docs/MULTI_TENANCY.md).
	 */
	@Query(value = "select platform.email_taken(:email, cast(:except as bigint))", nativeQuery = true)
	boolean emailTaken(@Param("email") String email, @Param("except") Long exceptId);

	default boolean existsByEmail(String email) {
		return emailTaken(email, null);
	}

	default boolean existsByEmailAndIdNot(String email, long id) {
		return emailTaken(email, id);
	}

	/** E-posta buyuk/kucuk harfe duyarli karsilastirilir (PostgreSQL varsayilani). */
	Optional<User> findFirstByEmail(String email);

	/** En yeni kullanici once; ayni {@code created_at}'te buyuk id once. */
	@Query(value = "select * from users order by created_at desc, id desc", nativeQuery = true)
	List<User> latest();

	@Query("select r.name from User u join u.roles r where u.id = :userId order by r.id")
	List<String> roleNames(@Param("userId") long userId);

	@Query("""
		select p.name from Permission p
		where p.id in (select direct.id from User u join u.directPermissions direct where u.id = :userId)
			or p.id in (select viaRole.id from User u join u.roles r join r.permissions viaRole where u.id = :userId)
		order by p.id
		""")
	List<String> permissionNames(@Param("userId") long userId);

}
