package com.olivamore.api.attendance;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/** {@link AttendanceGateFilter} fabrika filtresinden (sira 0) sonra. */
@Configuration(proxyBeanMethods = false)
class AttendanceWebConfig {

	@Bean
	FilterRegistrationBean<AttendanceGateFilter> attendanceGateFilter(AttendanceGate gate, JsonMapper json) {
		FilterRegistrationBean<AttendanceGateFilter> registration =
			new FilterRegistrationBean<>(new AttendanceGateFilter(gate, json));
		registration.addUrlPatterns("/api/*");
		registration.setOrder(10);
		return registration;
	}

}
