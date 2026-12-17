package com.olivamore.api.partner;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;
import java.util.Optional;

interface PartnerRepository extends JpaRepository<Partner, Long>, JpaSpecificationExecutor<Partner> {

	@Override
	@EntityGraph(attributePaths = "sites")
	Optional<Partner> findById(Long id);

	@Override
	@EntityGraph(attributePaths = "sites")
	List<Partner> findAll(Specification<Partner> specification, Sort sort);

	boolean existsByCode(String code);

	boolean existsByCodeAndIdNot(String code, long id);

	boolean existsByCustomerId(long customerId);

}
