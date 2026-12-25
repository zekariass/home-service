package com.homeservice.api.scheduling.agreement;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.core.NamedInterface;

import com.homeservice.api.HomeServiceApiApplication;

/**
 * Agreements are published by the scheduling module as its {@code agreement} named interface,
 * so booking can create one from an accepted offer and later modules can read and lock
 * occurrences, while the entities, repositories and transition tables stay internal.
 */
class AgreementModuleTests {

	static final ApplicationModule SCHEDULING = ApplicationModules.of(HomeServiceApiApplication.class)
		.getModuleByName("scheduling")
		.orElseThrow();

	@Test
	void theAgreementApiIsANamedInterfaceOfScheduling() {
		assertThat(SCHEDULING.getNamedInterfaces().stream().map(NamedInterface::getName)).contains("agreement",
				"policy");
		assertThat(SCHEDULING.isExposed(AgreementService.class)).isTrue();
		assertThat(SCHEDULING.isExposed(ChangeRequestService.class)).isTrue();
		assertThat(SCHEDULING.isExposed(NewAgreement.class)).isTrue();
		assertThat(SCHEDULING.isExposed(OccurrenceView.class)).isTrue();
		assertThat(SCHEDULING.isExposed(OccurrencesGenerated.class)).isTrue();
		assertThat(SCHEDULING.isExposed(NewServiceLocation.class)).isTrue();
		assertThat(SCHEDULING.isExposed(ServiceLocationView.class)).isTrue();
		assertThat(SCHEDULING.isExposed(InvalidServiceLocationException.class)).isTrue();
		assertThat(SCHEDULING.isExposed(NewJobDetails.class)).isTrue();
		assertThat(SCHEDULING.isExposed(AgreedServiceView.class)).isTrue();
		assertThat(SCHEDULING.isExposed(JobCardView.class)).isTrue();
		assertThat(SCHEDULING.isExposed(InvalidJobDetailsException.class)).isTrue();
	}

	@Test
	void itsPersistenceIsInternal() throws ClassNotFoundException {
		for (String name : new String[] { "com.homeservice.api.scheduling.persistence.AgreementEntity",
				"com.homeservice.api.scheduling.persistence.OccurrenceRepository",
				"com.homeservice.api.scheduling.persistence.ServiceLocationSnapshot",
				"com.homeservice.api.scheduling.persistence.JobDetailsSnapshot" }) {
			Class<?> type = Class.forName(name);
			assertThat(SCHEDULING.contains(type)).as(name).isTrue();
			assertThat(SCHEDULING.isExposed(type)).as(name).isFalse();
		}
	}

}
