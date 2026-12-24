package com.homeservice.api.communications.directory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.communications.RecipientDirectory;

/**
 * Provides the fake {@link RecipientDirectory} when
 * {@code home-service.communications.recipient-directory} is {@code fake} (local and test profiles).
 * Otherwise the module that owns contact details must provide one; without it the API stops at
 * start-up with a clear message.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/issues/24): contact details (phone
 * numbers from identity, P0.12; email and push tokens from the customer and provider modules) have
 * no owner that implements this port yet.
 */
@Configuration(proxyBeanMethods = false)
class RecipientDirectoryConfiguration {

	static final String PROPERTY = "home-service.communications.recipient-directory";

	@Bean
	@ConditionalOnProperty(name = PROPERTY, havingValue = "fake")
	FakeRecipientDirectory fakeRecipientDirectory() {
		return new FakeRecipientDirectory();
	}

	@Bean
	SmartInitializingSingleton recipientDirectoryIsConfigured(ObjectProvider<RecipientDirectory> directories) {
		return () -> {
			if (directories.getIfAvailable() == null) {
				throw new IllegalStateException("No recipient directory is configured: set " + PROPERTY
						+ " to 'fake', or provide a RecipientDirectory bean from the module that owns contact details.");
			}
		};
	}

}
