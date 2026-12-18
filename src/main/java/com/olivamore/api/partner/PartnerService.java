package com.olivamore.api.partner;

import com.olivamore.api.sales.CustomerAccounts;
import com.olivamore.api.shared.error.BusinessRuleException;
import com.olivamore.api.shared.error.HttpStatusException;
import com.olivamore.api.shared.error.ModelNotFoundException;
import com.olivamore.api.shared.validation.MessageKeys;
import com.olivamore.api.shared.validation.ValidationErrors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Firmalar ve tesisleri. Alici firmanin musteri kaydi burada acilir ve guncellenir: vergi numarasi ayni olan ve
 * baska firmaya bagli olmayan musteri varsa ona baglanir, yoksa yenisi acilir. Alicilik kalkinca musteri silinmez.
 */
@Service
class PartnerService {

	private final PartnerRepository partners;
	private final PartnerSiteRepository sites;
	private final CustomerAccounts customers;

	PartnerService(PartnerRepository partners, PartnerSiteRepository sites, CustomerAccounts customers) {
		this.partners = partners;
		this.sites = sites;
		this.customers = customers;
	}

	@Transactional(readOnly = true)
	List<PartnerResponse> all(Boolean isActive, String role, String search) {
		if (role != null && !PartnerSpecifications.ROLES.contains(role)) {
			ValidationErrors errors = new ValidationErrors();
			errors.add("role", MessageKeys.IN);
			errors.throwIfAny();
		}
		return partners.findAll(PartnerSpecifications.matching(isActive, role, search), Sort.by("name", "id"))
			.stream().map(PartnerResponse::of).toList();
	}

	@Transactional(readOnly = true)
	PartnerResponse get(long id) {
		return PartnerResponse.of(find(id));
	}

	@Transactional
	PartnerResponse create(CreatePartnerRequest request) {
		if (partners.existsByCode(request.code())) {
			throwCodeTaken();
		}
		Partner partner = partners.save(new Partner(request));
		syncCustomer(partner);
		return PartnerResponse.of(partner);
	}

	@Transactional
	PartnerResponse update(long id, UpdatePartnerRequest request) {
		Partner partner = find(id);
		if (request.code() != null && partners.existsByCodeAndIdNot(request.code(), id)) {
			throwCodeTaken();
		}
		partner.apply(request);
		syncCustomer(partner);
		partners.flush();
		return PartnerResponse.of(partner);
	}

	/** Musteri kaydi (bagliysa) kalir. Aracta ya da sevkiyatta kullanilan firma silinmez. */
	@Transactional
	void delete(long id) {
		partners.delete(find(id));
		flushDeletion("Bu firma araçlarda ya da sevkiyatlarda kullanılıyor, silinemez. Pasife alabilirsiniz.");
	}

	@Transactional
	PartnerSiteResponse createSite(long partnerId, CreatePartnerSiteRequest request) {
		return PartnerSiteResponse.of(sites.save(new PartnerSite(find(partnerId), request)));
	}

	@Transactional
	PartnerSiteResponse updateSite(long partnerId, long siteId, UpdatePartnerSiteRequest request) {
		PartnerSite site = findSite(partnerId, siteId);
		site.apply(request);
		return PartnerSiteResponse.of(site);
	}

	@Transactional
	void deleteSite(long partnerId, long siteId) {
		PartnerSite site = findSite(partnerId, siteId);
		// listede kalirsa firmanin PERSIST cascade'i silmeyi flush'ta geri alir
		site.getPartner().getSites().remove(site);
		sites.delete(site);
		flushDeletion("Bu tesis sevkiyatlarda kullanılıyor, silinemez. Pasife alabilirsiniz.");
	}

	/** Sevkiyatlar fabrikaya suzuldugu icin sayilamaz (RLS); kullanimi yabanci anahtar soyler. */
	private void flushDeletion(String message) {
		try {
			partners.flush();
		} catch (DataIntegrityViolationException e) {
			throw new BusinessRuleException(message);
		}
	}

	private void syncCustomer(Partner partner) {
		if (!partner.isBuyer()) {
			return;
		}
		Long linked = partner.getCustomerId();
		if (linked != null && customers.exists(linked)) {
			customers.update(linked, partner.account());
			return;
		}
		long customerId = customers.findByTaxNumber(partner.getTaxNumber())
			.filter(existing -> !partners.existsByCustomerId(existing))
			.map(existing -> {
				customers.update(existing, partner.account());
				return existing;
			})
			.orElseGet(() -> customers.open(partner.account()));
		partner.linkCustomer(customerId);
	}

	private Partner find(long id) {
		return partners.findById(id).orElseThrow(() -> new ModelNotFoundException("Partner", id));
	}

	private PartnerSite findSite(long partnerId, long siteId) {
		find(partnerId);
		PartnerSite site = sites.findById(siteId).orElseThrow(() -> new ModelNotFoundException("PartnerSite", siteId));
		if (site.getPartner().getId() != partnerId) {
			throw new HttpStatusException(404, "Bu tesis bu firmaya ait değil.");
		}
		return site;
	}

	private static void throwCodeTaken() {
		ValidationErrors errors = new ValidationErrors();
		errors.add("code", MessageKeys.UNIQUE);
		errors.throwIfAny();
	}

}
