package com.olivamore.api.factory;

import com.olivamore.api.shared.tenant.CompanyDirectory;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link FactoryFilter} guvenlik zincirinden (Spring Security, sira -100) sonra calisir: bean olarak degil
 * FilterRegistrationBean ile kaydedilir (bean olsaydi Spring Modulith insight proxy'lerdi).
 */
@Configuration(proxyBeanMethods = false)
class FactoryWebConfig {

	static final int ORDER = 0;

	@Bean
	FilterRegistrationBean<FactoryFilter> factoryFilter(Factories factories, CompanyDirectory companies,
		JsonMapper json) {
		FilterRegistrationBean<FactoryFilter> registration =
			new FilterRegistrationBean<>(new FactoryFilter(factories, companies, json));
		registration.addUrlPatterns("/api/*");
		registration.setOrder(ORDER);
		return registration;
	}

}
