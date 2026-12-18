package com.olivamore.api.shipment;

import com.olivamore.api.shared.tenant.CompanyDirectory;
import com.olivamore.api.shared.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Her gece, saklama suresi dolan konumlari siler ({@link VehicleTracking#purge}); bir sirketin hatasi digerlerini
 * durdurmaz. Testlerde kapali ({@code olive.tracking.schedule.enabled=false}).
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "olive.tracking.schedule.enabled", havingValue = "true", matchIfMissing = true)
class TrackingPurge {

	private static final Logger log = LoggerFactory.getLogger(TrackingPurge.class);

	private final VehicleTracking tracking;
	private final CompanyDirectory companies;

	TrackingPurge(VehicleTracking tracking, CompanyDirectory companies) {
		this.tracking = tracking;
		this.companies = companies;
	}

	@Scheduled(cron = "${olive.tracking.schedule.purge:0 30 0 * * *}")
	void run() {
		for (TenantContext.Company company : companies.active()) {
			try {
				int trips = TenantContext.allFactories(company, tracking::purge);
				if (trips > 0) {
					log.info("{} sirketinde {} seferin ham konumlari silindi", company.slug(), trips);
				}
			} catch (RuntimeException e) {
				log.warn("Konum temizligi {} sirketinde basarisiz: {}", company.slug(), e.getMessage());
			}
		}
	}

}
