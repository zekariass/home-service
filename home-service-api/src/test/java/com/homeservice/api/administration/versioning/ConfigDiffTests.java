package com.homeservice.api.administration.versioning;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigDiff.Change;
import com.homeservice.api.administration.versioning.ConfigDiff.Kind;

class ConfigDiffTests {

	private static final ConfigContent V1 = ConfigContent.parse("""
			{"name": "Deep cleaning", "hours": {"min": 4}, "addOns": ["windows", "balcony"], "pets": true}""");

	private static final ConfigContent V2 = ConfigContent.parse("""
			{"name": "Deep cleaning", "hours": {"min": 5, "max": 8}, "addOns": ["windows"],
			 "materials": "provider"}""");

	@Test
	void listsEveryAddedRemovedAndChangedValueInPathOrder() {
		ConfigDiff diff = ConfigDiff.between(V1, V2);

		assertThat(diff.changes()).containsExactly(new Change("/addOns/1", Kind.REMOVED, "\"balcony\"", null),
				new Change("/hours/max", Kind.ADDED, null, "8"), new Change("/hours/min", Kind.CHANGED, "4", "5"),
				new Change("/materials", Kind.ADDED, null, "\"provider\""),
				new Change("/pets", Kind.REMOVED, "true", null));
		assertThat(diff.identical()).isFalse();
		assertThat(diff.describe()).isEqualTo("""
				- /addOns/1: "balcony"
				+ /hours/max: 8
				~ /hours/min: 4 -> 5
				+ /materials: "provider"
				- /pets: true
				""");
	}

	@Test
	void identicalContentsHaveNoChanges() {
		ConfigDiff diff = ConfigDiff.between(V1, ConfigContent.parse(V1.json()));

		assertThat(diff.identical()).isTrue();
		assertThat(diff.describe()).isEqualTo("(no changes)");
	}

	@Test
	void withoutAnEarlierVersionEveryTopLevelPropertyIsAdded() {
		assertThat(ConfigDiff.between(null, ConfigContent.parse("{\"b\": [1], \"a\": {\"x\": 1}}")).changes())
			.containsExactly(new Change("/a", Kind.ADDED, null, "{\"x\":1}"),
					new Change("/b", Kind.ADDED, null, "[1]"));
	}

	@Test
	void aValueThatChangesTypeIsOneChangeAndPathsAreEscaped() {
		ConfigDiff diff = ConfigDiff.between(ConfigContent.parse("{\"a/b~c\": {\"x\": 1}}"),
				ConfigContent.parse("{\"a/b~c\": [1]}"));

		assertThat(diff.changes()).containsExactly(new Change("/a~1b~0c", Kind.CHANGED, "{\"x\":1}", "[1]"));
	}

	@Test
	void aChangedDecimalScaleIsAChange() {
		assertThat(ConfigDiff.between(ConfigContent.parse("{\"rate\": 1.5}"), ConfigContent.parse("{\"rate\": 1.50}"))
			.changes()).containsExactly(new Change("/rate", Kind.CHANGED, "1.5", "1.50"));
	}

}
