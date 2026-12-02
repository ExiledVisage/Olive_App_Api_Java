package com.olivamore.api.platform;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@link AuditFilter} guvenlik zincirinden sonra, fabrika suzgecinin disinda (cevap kodu belli olunca yazar).
 * FilterRegistrationBean ile kaydedilir (bean olsaydi Spring Modulith insight proxy'lerdi).
 */
@Configuration(proxyBeanMethods = false)
class PlatformWebConfig {

	/** FactoryFilter'dan (0) once: kaydi fabrika kapsami kapandiktan sonra yazar. */
	static final int ORDER = -1;

	@Bean
	FilterRegistrationBean<AuditFilter> auditFilter(AuditLog audit) {
		FilterRegistrationBean<AuditFilter> registration = new FilterRegistrationBean<>(new AuditFilter(audit));
		registration.addUrlPatterns("/api/*");
		registration.setOrder(ORDER);
		return registration;
	}

}
