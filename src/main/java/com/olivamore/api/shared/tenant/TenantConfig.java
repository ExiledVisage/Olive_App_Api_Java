package com.olivamore.api.shared.tenant;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import javax.sql.DataSource;

/**
 * Uygulamanin DataSource'u {@link TenantScopedDataSource} ile sarilir (migration, JPA ve JdbcClient ayni yoldan).
 * {@code olive.tenancy.system-search-path}: kapsamsiz baglantinin semalari; sunucuda yalniz {@code platform}, testlerde
 * dogrudan SQL yazan testler icin demo sirketi de eklenir.
 */
@Configuration(proxyBeanMethods = false)
class TenantConfig {

	@Bean
	static BeanPostProcessor tenantScopedDataSource(Environment environment) {
		String searchPath = environment.getProperty("olive.tenancy.system-search-path", "platform");
		return new BeanPostProcessor() {
			@Override
			public Object postProcessAfterInitialization(Object bean, String beanName) {
				if (bean instanceof DataSource dataSource && !(bean instanceof TenantScopedDataSource)) {
					return new TenantScopedDataSource(dataSource, searchPath);
				}
				return bean;
			}
		};
	}

}
