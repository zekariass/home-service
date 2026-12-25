package com.homeservice.api.assignment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersions;

/**
 * The ranking configuration of the candidate search (Design §8.2: "Admin can tune the weights per
 * market"; assignment.yaml RANKING, CONFIGURATION): versioned configuration (P0.20) of type
 * {@value #TYPE_NAME}, key {@value #KEY}, per market. A search names the version it used, for
 * example {@code assignment.ranking/default/1}.
 * <p>
 * OPEN-QUESTION (P1.C0-C, Q4; https://github.com/zekariass/home-service/pull/50): the weights, the
 * component formulas and the recommended count are business rules the design leaves open. This
 * content holds the weights, the recommended count and the neutral values of RATING (no published
 * rating) and LANGUAGE (no language requested): placeholder, the contract's ILLUSTRATIVE values,
 * published as version 1 at start-up by {@link RankingSeed} and changed only through the
 * configuration versions (an Admin screen for them is a follow-up). The component formulas are not
 * configuration: they are code in {@link CandidateSearch}, each marked there with the same open
 * question, and changing one is a code change.
 * <p>
 * Publishing needs no maker-checker approval: Design §9.2 does not list ranking changes.
 */
@Configuration(proxyBeanMethods = false)
class RankingConfig {

	static final String TYPE_NAME = "assignment.ranking";

	static final String KEY = "default";

	static final int SCHEMA_VERSION = 1;

	static final ConfigType TYPE = ConfigType.builder(TYPE_NAME, SCHEMA_VERSION).validator(RankingConfig::problems).build();

	/**
	 * The content of a ranking version.
	 *
	 * @param weights one weight from 0 to 1 per factor, summing to 1
	 * @param recommendedCandidateCount how many of the best-scored candidates without flags are
	 * RECOMMENDED; assigning any other is an override
	 * @param neutralRating the RATING value of a provider without a published rating
	 * @param neutralLanguage the LANGUAGE value when no language is requested
	 * @param illustrative whether these are placeholder values, not the owner's
	 */
	record Content(Map<RankingFactor, BigDecimal> weights, int recommendedCandidateCount, BigDecimal neutralRating,
			BigDecimal neutralLanguage, boolean illustrative) {

		Content {
			weights = Map.copyOf(weights);
		}

		BigDecimal weight(RankingFactor factor) {
			return Objects.requireNonNull(this.weights.get(factor), factor.name());
		}

	}

	/** The contract's ILLUSTRATIVE values (assignment.yaml, CONFIGURATION, Q4). */
	static Content illustrative() {
		Map<RankingFactor, BigDecimal> weights = new EnumMap<>(RankingFactor.class);
		weights.put(RankingFactor.DISTANCE, new BigDecimal("0.35"));
		weights.put(RankingFactor.CONTINUITY, new BigDecimal("0.25"));
		weights.put(RankingFactor.RATING, new BigDecimal("0.15"));
		weights.put(RankingFactor.WORKLOAD, new BigDecimal("0.15"));
		weights.put(RankingFactor.CERTIFICATION, new BigDecimal("0.05"));
		weights.put(RankingFactor.LANGUAGE, new BigDecimal("0.05"));
		return new Content(weights, 3, new BigDecimal("0.5"), new BigDecimal("0.5"), true);
	}

	static List<String> problems(ConfigContent content) {
		Content ranking;
		try {
			ranking = content.read(Content.class);
		}
		catch (RuntimeException ex) {
			return List.of("The content is not a ranking configuration: weights, recommendedCandidateCount, "
					+ "neutralRating, neutralLanguage and illustrative.");
		}
		List<String> problems = new ArrayList<>();
		BigDecimal sum = BigDecimal.ZERO;
		for (RankingFactor factor : RankingFactor.values()) {
			BigDecimal weight = ranking.weights().get(factor);
			if (weight == null) {
				problems.add("A weight for " + factor + " is required.");
			}
			else if (!fraction(weight)) {
				problems.add("The weight of " + factor + " is from 0 to 1.");
			}
			else {
				sum = sum.add(weight);
			}
		}
		if (problems.isEmpty() && sum.compareTo(BigDecimal.ONE) != 0) {
			problems.add("The weights add up to 1.");
		}
		if (ranking.recommendedCandidateCount() < 1) {
			problems.add("At least one candidate is recommended.");
		}
		if (ranking.neutralRating() == null || !fraction(ranking.neutralRating())) {
			problems.add("The neutral rating value is from 0 to 1.");
		}
		if (ranking.neutralLanguage() == null || !fraction(ranking.neutralLanguage())) {
			problems.add("The neutral language value is from 0 to 1.");
		}
		return problems;
	}

	private static boolean fraction(BigDecimal value) {
		return value.signum() >= 0 && value.compareTo(BigDecimal.ONE) <= 0;
	}

	/** The version in effect at {@code at} in the current market, read with its content. */
	static Active activeAt(ConfigVersions versions, Instant at) {
		ConfigVersion version = versions.activeAt(TYPE, KEY, at)
			.orElseThrow(() -> new IllegalStateException(
					"No " + TYPE_NAME + "/" + KEY + " version is in effect in this market"));
		return new Active(version.ref().toString(), version.content().read(Content.class));
	}

	/** A ranking version: its reference, for example {@code assignment.ranking/default/1}, and content. */
	record Active(String ref, Content content) {

	}

	@Bean
	ConfigType assignmentRankingConfigType() {
		return TYPE;
	}

}
