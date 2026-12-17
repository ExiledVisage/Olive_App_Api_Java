package com.olivamore.api.partner;

import com.olivamore.api.sales.CustomerAccounts;
import com.olivamore.api.shared.json.Patch;
import com.olivamore.api.shared.persistence.AuditedEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/** Baska bir sirket (firma): alici, gonderici, nakliyeci; birden fazla rolde olabilir. */
@Entity
@Table(name = "partners")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class Partner extends AuditedEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false)
	private String name;

	@Column(nullable = false)
	private String code;

	private String taxNumber;

	private String taxOffice;

	private String phone;

	private String email;

	private String city;

	private String district;

	private String address;

	private String note;

	@Column(name = "is_buyer", nullable = false)
	private boolean buyer;

	@Column(name = "is_sender", nullable = false)
	private boolean sender;

	@Column(name = "is_carrier", nullable = false)
	private boolean carrier;

	/** Alici olunca acilan musteri; alicilik kalksa da bag kalir (gecmis siparisler). */
	private Long customerId;

	@Column(name = "is_active", nullable = false)
	private boolean active = true;

	@OneToMany(mappedBy = "partner", cascade = {CascadeType.PERSIST, CascadeType.REMOVE})
	@OrderBy("id")
	private List<PartnerSite> sites = new ArrayList<>();

	Partner(CreatePartnerRequest request) {
		name = request.name();
		code = request.code();
		taxNumber = request.taxNumber();
		taxOffice = request.taxOffice();
		phone = request.phone();
		email = request.email();
		city = request.city();
		district = request.district();
		address = request.address();
		note = request.note();
		buyer = Boolean.TRUE.equals(request.isBuyer());
		sender = Boolean.TRUE.equals(request.isSender());
		carrier = Boolean.TRUE.equals(request.isCarrier());
		if (request.isActive() != null) {
			active = request.isActive();
		}
		if (request.sites() != null) {
			request.sites().forEach(site -> sites.add(new PartnerSite(this, site)));
		}
	}

	/** Gelmeyen alanlar degismez. */
	void apply(UpdatePartnerRequest request) {
		if (request.name() != null) {
			name = request.name();
		}
		if (request.code() != null) {
			code = request.code();
		}
		Patch.ifPresent(request.taxNumber(), value -> taxNumber = value);
		Patch.ifPresent(request.taxOffice(), value -> taxOffice = value);
		Patch.ifPresent(request.phone(), value -> phone = value);
		Patch.ifPresent(request.email(), value -> email = value);
		Patch.ifPresent(request.city(), value -> city = value);
		Patch.ifPresent(request.district(), value -> district = value);
		Patch.ifPresent(request.address(), value -> address = value);
		Patch.ifPresent(request.note(), value -> note = value);
		if (request.isBuyer() != null) {
			buyer = request.isBuyer();
		}
		if (request.isSender() != null) {
			sender = request.isSender();
		}
		if (request.isCarrier() != null) {
			carrier = request.isCarrier();
		}
		if (request.isActive() != null) {
			active = request.isActive();
		}
	}

	void linkCustomer(long customerId) {
		this.customerId = customerId;
	}

	/** Musteriye gecen bilgiler. */
	CustomerAccounts.Account account() {
		return new CustomerAccounts.Account(name, phone, email, taxNumber, taxOffice, city, district, address, active);
	}

}
