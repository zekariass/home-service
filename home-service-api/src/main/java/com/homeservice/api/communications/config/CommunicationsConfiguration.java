package com.homeservice.api.communications.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registers {@link CommunicationsProperties}. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CommunicationsProperties.class)
class CommunicationsConfiguration {

}
