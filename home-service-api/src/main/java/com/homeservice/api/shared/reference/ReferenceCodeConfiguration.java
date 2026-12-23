package com.homeservice.api.shared.reference;

import java.security.SecureRandom;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ReferenceCodeConfiguration {

	@Bean
	ReferenceCodeGenerator referenceCodeGenerator() {
		return new ReferenceCodeGenerator(new SecureRandom());
	}

}
