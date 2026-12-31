package com.homeservice.api.fulfilment;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registers fulfilment's settings and secrets. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ FulfilmentProperties.class, FulfilmentSecrets.class })
class FulfilmentConfiguration {

}
