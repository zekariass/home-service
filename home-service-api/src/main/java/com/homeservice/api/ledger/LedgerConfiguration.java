package com.homeservice.api.ledger;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Binds {@link LedgerProperties} and {@link PayoutProperties}. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ LedgerProperties.class, PayoutProperties.class })
class LedgerConfiguration {

}
