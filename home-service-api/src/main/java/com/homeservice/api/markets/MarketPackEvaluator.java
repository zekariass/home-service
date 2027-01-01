package com.homeservice.api.markets;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.markets.MarketPackView.Evidence;
import com.homeservice.api.markets.MarketPackView.Failure;
import com.homeservice.api.markets.MarketPackView.Item;
import com.homeservice.api.markets.MarketPackView.ItemStatus;
import com.homeservice.api.markets.persistence.MarketEntity;
import com.homeservice.api.markets.persistence.PackEvidenceEntity;
import com.homeservice.api.markets.persistence.PackEvidenceRepository;
import com.homeservice.api.shared.market.MarketScope;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Evaluates a market's Market Pack now (markets.yaml, MARKET PACK) and its fingerprint (GO-LIVE).
 * Runs in the market's scope, inside the caller's transaction; plain reads only, so it takes no
 * lock beyond the market row its caller holds (LOCK ORDER).
 * <p>
 * The markets module evaluates CURRENCY_AND_ROUNDING (the {@code general} section in effect),
 * COVERAGE_ZONES (the coverage zones, failing closed on an illustrative active zone) and
 * NO_SCHEDULED_SETTINGS_VERSIONS itself. Every other AUTOMATIC item is a {@link MarketPackCheck}
 * of the module that owns its data, or of this module's later sections; until that check exists the
 * item FAILS with {@value MarketPackView#NOT_AVAILABLE_YET}, so no market can go live before it
 * (fail closed).
 * <p>
 * The fingerprint covers only the markets module's configuration (placeholder (a) of
 * OPEN-QUESTION P1.Y0-C Q18, https://github.com/zekariass/home-service/pull/109): for the settings
 * sections, the ref and effectiveFrom of the version in effect and of every published version not
 * yet in effect; the cities, sub-cities and coverage zones with their versions; and the evidence
 * records with theirs.
 */
@Component
class MarketPackEvaluator {

	/** The AUTOMATIC items this module evaluates itself; no {@link MarketPackCheck} may claim them. */
	static final Set<MarketPackItem> OWN_CHECKS = Set.of(MarketPackItem.CURRENCY_AND_ROUNDING,
			MarketPackItem.COVERAGE_ZONES, MarketPackItem.NO_SCHEDULED_SETTINGS_VERSIONS);

	private final ConfigVersions versions;

	private final MarketSettingsTypes types;

	private final PackEvidenceRepository evidence;

	private final JdbcClient jdbc;

	private final Clock clock;

	private final Map<MarketPackItem, MarketPackCheck> checks;

	MarketPackEvaluator(ConfigVersions versions, MarketSettingsTypes types, PackEvidenceRepository evidence,
			JdbcClient jdbc, Clock clock, List<MarketPackCheck> checks) {
		this.versions = versions;
		this.types = types;
		this.evidence = evidence;
		this.jdbc = jdbc;
		this.clock = clock;
		this.checks = byItem(checks);
	}

	private static Map<MarketPackItem, MarketPackCheck> byItem(List<MarketPackCheck> checks) {
		Map<MarketPackItem, MarketPackCheck> byItem = new EnumMap<>(MarketPackItem.class);
		for (MarketPackCheck check : checks) {
			for (MarketPackItem item : check.items()) {
				if (item.kind() != MarketPackItem.Kind.AUTOMATIC || OWN_CHECKS.contains(item)) {
					throw new IllegalStateException("A MarketPackCheck cannot evaluate " + item);
				}
				if (byItem.put(item, check) != null) {
					throw new IllegalStateException("Two MarketPackChecks evaluate " + item);
				}
			}
		}
		return byItem;
	}

	/** The Market Pack of the market, which must be the current market. */
	MarketPackView evaluate(MarketEntity market) {
		UUID marketId = MarketScope.require();
		if (!marketId.equals(market.getId())) {
			throw new IllegalArgumentException("The Market Pack is evaluated in its own market's scope");
		}
		Instant now = this.clock.instant();
		// Every settings section's version in effect and its published versions not yet in effect, in
		// the sections' order: NO_SCHEDULED_SETTINGS_VERSIONS and the fingerprint cover them all.
		Map<MarketSettingsSection, Optional<ConfigVersion>> inEffect = new EnumMap<>(MarketSettingsSection.class);
		Map<MarketSettingsSection, List<ConfigVersion>> scheduled = new EnumMap<>(MarketSettingsSection.class);
		for (MarketSettingsSection section : MarketSettingsSection.values()) {
			ConfigType type = this.types.of(section);
			inEffect.put(section, this.versions.activeAt(type, MarketSetupConfiguration.KEY, now));
			scheduled.put(section, this.versions.history(type, MarketSetupConfiguration.KEY)
				.stream()
				.filter(version -> version.scheduledAt(now))
				.toList());
		}
		Optional<ConfigVersion> generalInEffect = inEffect.get(MarketSettingsSection.GENERAL);
		Map<String, PackEvidenceEntity> evidenceByItem = this.evidence.findAllByOrderByItem()
			.stream()
			.collect(Collectors.toMap(PackEvidenceEntity::getItem, Function.identity()));
		List<Item> items = new ArrayList<>();
		for (MarketPackItem code : MarketPackItem.values()) {
			if (code.kind() == MarketPackItem.Kind.EVIDENCE) {
				items.add(evidenceItem(code, evidenceByItem.get(code.name())));
			}
			else {
				items.add(automatic(code, failures(code, marketId, generalInEffect, scheduled)));
			}
		}
		boolean complete = items.stream().allMatch(Item::done);
		String fingerprint = fingerprint(marketId, inEffect, scheduled, evidenceByItem);
		return new MarketPackView(market.getCode(), MarketStatus.of(market.isActive()), complete, now, fingerprint,
				items);
	}

	private List<Failure> failures(MarketPackItem code, UUID marketId, Optional<ConfigVersion> generalInEffect,
			Map<MarketSettingsSection, List<ConfigVersion>> scheduled) {
		return switch (code) {
			case CURRENCY_AND_ROUNDING -> generalInEffect.isPresent() ? List.of()
					: List.of(Failure.inSection("section_not_in_effect", GeneralSettings.SECTION, null));
			case COVERAGE_ZONES -> coverageZoneFailures(marketId);
			case NO_SCHEDULED_SETTINGS_VERSIONS -> scheduled.entrySet()
				.stream()
				.flatMap(section -> section.getValue()
					.stream()
					.map(version -> Failure.inSection("scheduled_version", section.getKey().code(),
							version.ref().toString())))
				.toList();
			default -> {
				MarketPackCheck check = this.checks.get(code);
				yield (check == null) ? List.of(Failure.of(MarketPackView.NOT_AVAILABLE_YET)) : check.evaluate(code, marketId);
			}
		};
	}

	private List<Failure> coverageZoneFailures(UUID marketId) {
		List<ZoneRow> zones = this.jdbc
			.sql("select id, illustrative from coverage_zones where market_id = :marketId and active order by id")
			.param("marketId", marketId)
			.query((row, number) -> new ZoneRow(row.getObject("id", UUID.class), row.getBoolean("illustrative")))
			.list();
		List<Failure> failures = new ArrayList<>();
		if (zones.stream().noneMatch(zone -> !zone.illustrative())) {
			failures.add(Failure.of("no_active_zone"));
		}
		zones.stream()
			.filter(ZoneRow::illustrative)
			.forEach(zone -> failures.add(Failure.about("zone_illustrative", zone.id().toString())));
		return failures;
	}

	private static Item automatic(MarketPackItem code, List<Failure> failures) {
		return new Item(code, code.kind(), failures.isEmpty() ? ItemStatus.PASSED : ItemStatus.FAILED, failures, null);
	}

	static Item evidenceItem(MarketPackItem code, @Nullable PackEvidenceEntity record) {
		if (record == null || record.getStatus() == PackEvidenceEntity.Status.MISSING) {
			return new Item(code, code.kind(), ItemStatus.MISSING, List.of(), null);
		}
		ItemStatus outcome = ItemStatus.valueOf(record.getStatus().name());
		Evidence evidence = new Evidence(outcome, java.util.Objects.requireNonNull(record.getReference()),
				record.getNote(), java.util.Objects.requireNonNull(record.getRecordedBy()),
				java.util.Objects.requireNonNull(record.getRecordedAt()), record.getVersion());
		return new Item(code, code.kind(), outcome, List.of(), evidence);
	}

	private String fingerprint(UUID marketId, Map<MarketSettingsSection, Optional<ConfigVersion>> inEffect,
			Map<MarketSettingsSection, List<ConfigVersion>> scheduled, Map<String, PackEvidenceEntity> evidenceByItem) {
		StringBuilder inputs = new StringBuilder();
		for (MarketSettingsSection section : MarketSettingsSection.values()) {
			inEffect.get(section).ifPresent(version -> line(inputs, "in-effect", version.ref(), version.effectiveFrom()));
			scheduled.get(section).forEach(version -> line(inputs, "scheduled", version.ref(), version.effectiveFrom()));
		}
		for (String table : List.of("cities", "sub_cities", "coverage_zones")) {
			this.jdbc.sql("select id, version from " + table + " where market_id = :marketId order by id")
				.param("marketId", marketId)
				.query((row, number) -> row.getObject("id", UUID.class) + " " + row.getLong("version"))
				.list()
				.forEach(record -> line(inputs, table, record));
		}
		evidenceByItem.values()
			.stream()
			.sorted(java.util.Comparator.comparing(PackEvidenceEntity::getItem))
			.forEach(record -> line(inputs, "evidence", record.getItem(), record.getStatus(), record.getVersion()));
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(inputs.toString().getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static void line(StringBuilder inputs, Object... parts) {
		for (int i = 0; i < parts.length; i++) {
			inputs.append(i == 0 ? "" : " ").append(parts[i]);
		}
		inputs.append('\n');
	}

	private record ZoneRow(UUID id, boolean illustrative) {

	}

}
