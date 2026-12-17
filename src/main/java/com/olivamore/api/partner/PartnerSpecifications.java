package com.olivamore.api.partner;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class PartnerSpecifications {

	/** {@code ?role} degerleri ve entity alanlari. */
	static final List<String> ROLES = List.of("buyer", "sender", "carrier");

	private PartnerSpecifications() {
	}

	/**
	 * @param isActive {@code null} ise filtre yok
	 * @param role     buyer, sender, carrier; {@code null} ise filtre yok
	 * @param search   ad, kod ya da vergi numarasinda buyuk/kucuk harfe duyarsiz; bos ise filtre yok
	 */
	static Specification<Partner> matching(Boolean isActive, String role, String search) {
		return (root, query, cb) -> {
			List<Predicate> predicates = new ArrayList<>();
			if (isActive != null) {
				predicates.add(cb.equal(root.get("active"), isActive));
			}
			if (role != null) {
				predicates.add(cb.isTrue(root.get(role)));
			}
			if (search != null && !search.isBlank()) {
				String like = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
				predicates.add(cb.or(cb.like(cb.lower(root.get("name")), like),
					cb.like(cb.lower(root.get("code")), like), cb.like(root.get("taxNumber"), like)));
			}
			return cb.and(predicates.toArray(Predicate[]::new));
		};
	}

}
