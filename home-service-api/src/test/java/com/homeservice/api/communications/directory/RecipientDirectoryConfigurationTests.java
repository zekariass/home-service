package com.homeservice.api.communications.directory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.homeservice.api.communications.NotificationChannel;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.communications.RecipientDirectory;

/** The fake directory only where asked for; without any directory the API refuses to start. */
class RecipientDirectoryConfigurationTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withUserConfiguration(RecipientDirectoryConfiguration.class);

	@Test
	void theFakeIsUsedWhenThePropertyAsksForIt() {
		runner.withPropertyValues("home-service.communications.recipient-directory=fake")
			.run(context -> assertThat(context).getBean(RecipientDirectory.class).isInstanceOf(FakeRecipientDirectory.class));
	}

	@Test
	void withoutADirectoryTheApplicationDoesNotStart() {
		runner.run(context -> assertThat(context).hasFailed()
			.getFailure()
			.hasMessageContaining("No recipient directory is configured"));
	}

	@Test
	void fakeAddressesAreObviouslyFakeAndTheInboxUsesTheRecipientsId() {
		FakeRecipientDirectory directory = new FakeRecipientDirectory();
		Recipient customer = Recipient.customer(UUID.fromString("01a2a8fe-ca80-7000-8000-000000000001"));

		assertThat(directory.address(customer, NotificationChannel.SMS))
			.contains("fake-sms:customer:01a2a8fe-ca80-7000-8000-000000000001");
		assertThat(FakeRecipientDirectory.addressOf(customer, NotificationChannel.IN_APP))
			.isEqualTo("01a2a8fe-ca80-7000-8000-000000000001");
		directory.makeUnreachable(customer, NotificationChannel.SMS);
		assertThat(directory.address(customer, NotificationChannel.SMS)).isEmpty();
	}

}
