package com.homeservice.api.support;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** The support module's application settings. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SosProperties.class)
class SupportConfiguration {

}
