package com.homeservice.api.shared.id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class UuidV7Tests {

	@Test
	void idsAreRfc9562Version7() {
		UUID id = UuidV7.next();

		assertThat(id.version()).isEqualTo(7);
		assertThat(id.variant()).isEqualTo(2);
		assertThat(UuidV7.isVersion7(id)).isTrue();
	}

	@Test
	void idsAreUniqueAndOrderedEvenWithinOneMillisecond() {
		List<UUID> ids = new ArrayList<>();
		for (int i = 0; i < 20_000; i++) {
			ids.add(UuidV7.next());
		}

		assertThat(new HashSet<>(ids)).hasSameSizeAs(ids);
		assertThat(ids).isSortedAccordingTo(UUID::compareTo);
		// Unsigned byte order, as PostgreSQL sorts uuid values, gives the same order.
		assertThat(ids).isSortedAccordingTo((a, b) -> a.toString().compareTo(b.toString()));
	}

	@Test
	void theTimestampIsTheCreationTime() {
		Instant before = Instant.now().minusMillis(1);
		UUID id = UuidV7.next();

		assertThat(UuidV7.timestampOf(id)).isBetween(before, Instant.now().plus(Duration.ofSeconds(1)));
	}

	@Test
	void randomUuidsAreNotVersion7() {
		UUID random = UUID.randomUUID();

		assertThat(UuidV7.isVersion7(random)).isFalse();
		assertThatIllegalArgumentException().isThrownBy(() -> UuidV7.timestampOf(random));
	}

}
