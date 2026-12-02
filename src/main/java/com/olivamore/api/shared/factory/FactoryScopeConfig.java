package com.olivamore.api.shared.factory;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/** Uygulamanin DataSource'u {@link FactoryScopedDataSource} ile sarilir (Flyway, JPA ve JdbcClient ayni yoldan). */
@Configuration(proxyBeanMethods = false)
class FactoryScopeConfig {

	@Bean
	static BeanPostProcessor factoryScopedDataSource() {
		return new BeanPostProcessor() {
			@Override
			public Object postProcessAfterInitialization(Object bean, String beanName) {
				if (bean instanceof DataSource dataSource && !(bean instanceof FactoryScopedDataSource)) {
					return new FactoryScopedDataSource(dataSource);
				}
				return bean;
			}
		};
	}

}
