package com.homeservice.api.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.net.URI;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import com.homeservice.api.shared.storage.StorageProperties.EncryptionMode;
import com.homeservice.api.shared.storage.StorageProperties.PurposeRules;
import com.homeservice.api.shared.storage.StorageProperties.Retention;

class StoragePropertiesTests {

	static final Retention RETENTION = new Retention(Duration.ofDays(3), Duration.ofDays(2), Duration.ofDays(1));

	@Test
	void acceptsValidSettings() {
		StorageProperties properties = properties(EncryptionMode.AES256, true, Duration.ofMinutes(5), allPurposes());

		assertThat(properties.rulesFor(FilePurpose.POLICE_CLEARANCE).minimumClassification())
			.isEqualTo(FileClassification.SENSITIVE);
		assertThat(properties.retention().periodFor(FileClassification.CHILD_OR_ELDERLY)).isEqualTo(Duration.ofDays(1));
	}

	@Test
	void refusesUrlsLongerThanAnHour() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> properties(EncryptionMode.AES256, true, Duration.ofMinutes(61), allPurposes()))
			.withMessageContaining("download-url-expiry");
	}

	@Test
	void refusesNoEncryptionWhenEncryptionIsRequired() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> properties(EncryptionMode.NONE, true, Duration.ofMinutes(5), allPurposes()))
			.withMessageContaining("server-side-encryption");
	}

	@Test
	void refusesAnAbandonedUploadWindowNotLongerThanTheUploadUrlPlusSkew() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new StorageProperties(URI.create("http://localhost:1"), null, "us-east-1", "bucket", true,
					"a", "b", EncryptionMode.AES256, null, true, Duration.ofMinutes(5), Duration.ofMinutes(10),
					Duration.ofMinutes(15), RETENTION, allPurposes()))
			.withMessageContaining("abandoned-upload-after");
	}

	@Test
	void refusesAPurposeWithoutRules() {
		Map<FilePurpose, PurposeRules> purposes = allPurposes();
		purposes.remove(FilePurpose.HEALTH_CERTIFICATE);

		assertThatIllegalArgumentException()
			.isThrownBy(() -> properties(EncryptionMode.AES256, true, Duration.ofMinutes(5), purposes))
			.withMessageContaining("HEALTH_CERTIFICATE");
	}

	@Test
	void refusesAMaximumSizeAboveTheInMemoryLimit() {
		assertThatIllegalArgumentException().isThrownBy(() -> new PurposeRules(Set.of(FileContentType.PDF),
				DataSize.ofMegabytes(26), FileClassification.SENSITIVE));
	}

	private static StorageProperties properties(EncryptionMode encryption, boolean requireEncryption,
			Duration downloadExpiry, Map<FilePurpose, PurposeRules> purposes) {
		return new StorageProperties(URI.create("http://localhost:1"), null, "us-east-1", "bucket", true, "a", "b",
				encryption, null, requireEncryption, downloadExpiry, Duration.ofMinutes(5), Duration.ofHours(1),
				RETENTION, purposes);
	}

	private static Map<FilePurpose, PurposeRules> allPurposes() {
		Map<FilePurpose, PurposeRules> purposes = new EnumMap<>(FilePurpose.class);
		for (FilePurpose purpose : FilePurpose.values()) {
			purposes.put(purpose, new PurposeRules(Set.of(FileContentType.PDF), DataSize.ofMegabytes(1),
					purpose == FilePurpose.COMPLETION_PHOTO ? FileClassification.NORMAL : FileClassification.SENSITIVE));
		}
		return purposes;
	}

}
