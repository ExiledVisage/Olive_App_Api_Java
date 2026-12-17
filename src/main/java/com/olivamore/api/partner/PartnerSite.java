package com.olivamore.api.partner;

import com.olivamore.api.shared.json.Patch;
import com.olivamore.api.shared.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/** Firmanin tesisi (fabrika, depo, sube); sevkiyatin firma ucu. */
@Entity
@Table(name = "partner_sites")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class PartnerSite extends AuditedEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "partner_id")
	private Partner partner;

	@Column(nullable = false)
	private String name;

	private String city;

	private String district;

	private String address;

	private BigDecimal latitude;

	private BigDecimal longitude;

	private String note;

	@Column(name = "is_active", nullable = false)
	private boolean active = true;

	PartnerSite(Partner partner, CreatePartnerSiteRequest request) {
		this.partner = partner;
		name = request.name();
		city = request.city();
		district = request.district();
		address = request.address();
		latitude = request.latitude();
		longitude = request.longitude();
		note = request.note();
		if (request.isActive() != null) {
			active = request.isActive();
		}
	}

	/** Gelmeyen alanlar degismez. */
	void apply(UpdatePartnerSiteRequest request) {
		if (request.name() != null) {
			name = request.name();
		}
		Patch.ifPresent(request.city(), value -> city = value);
		Patch.ifPresent(request.district(), value -> district = value);
		Patch.ifPresent(request.address(), value -> address = value);
		Patch.ifPresent(request.latitude(), value -> latitude = value);
		Patch.ifPresent(request.longitude(), value -> longitude = value);
		Patch.ifPresent(request.note(), value -> note = value);
		if (request.isActive() != null) {
			active = request.isActive();
		}
	}

}
