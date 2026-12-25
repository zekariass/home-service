package com.homeservice.api.provider.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import com.homeservice.api.provider.web.AvailabilityRequests.MyProviderProfileChanges;
import com.homeservice.api.provider.web.ProviderRequests.AdminProviderChanges;

/**
 * PATCH bodies tell a field left out (unchanged) from a field sent as null (removed): Jackson on
 * its own reads both as an empty {@code Optional}, which would remove the years of experience and
 * the home location on every change.
 */
class ProviderRequestsTests {

	private final JsonMapper mapper = JsonMapper.builder().build();

	@Test
	void aRemovableFieldLeftOutIsUnchanged() {
		AdminProviderChanges admin = this.mapper.readValue("{\"lockVersion\":1,\"firstName\":\"Delta\"}",
				AdminProviderChanges.class);
		MyProviderProfileChanges own = this.mapper.readValue("{\"lockVersion\":1,\"languages\":[\"am\"]}",
				MyProviderProfileChanges.class);

		assertThat(admin.yearsOfExperience()).isNull();
		assertThat(admin.homeLocation()).isNull();
		assertThat(own.yearsOfExperience()).isNull();
		assertThat(own.homeLocation()).isNull();
	}

	@Test
	void aRemovableFieldSentAsNullIsRemoved() {
		MyProviderProfileChanges own = this.mapper.readValue(
				"{\"lockVersion\":1,\"yearsOfExperience\":null,\"homeLocation\":null}", MyProviderProfileChanges.class);

		assertThat(own.yearsOfExperience()).isEqualTo(Optional.empty());
		assertThat(own.homeLocation()).isEqualTo(Optional.empty());
	}

	@Test
	void aRemovableFieldSentWithAValueIsChanged() {
		AdminProviderChanges admin = this.mapper.readValue(
				"{\"lockVersion\":1,\"yearsOfExperience\":4,\"homeLocation\":{\"latitude\":8.995,\"longitude\":38.8}}",
				AdminProviderChanges.class);

		assertThat(admin.yearsOfExperience()).contains(4);
		assertThat(admin.homeLocation()).hasValueSatisfying(home -> assertThat(home.latitude()).isEqualTo(8.995));
	}

}
