package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.ALL;
import static com.homeservice.api.provider.ProviderFixtures.STAFF;
import static com.homeservice.api.provider.ProviderFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.time.TestClock;

/**
 * The level the training module's awards set on a provider record (training.yaml "MODULE
 * OWNERSHIP", Q7): an award raises it and never lowers it, a revocation or an expiry lowers it and
 * never raises it, every change bumps the record's version, is in the AuditLog and is announced as
 * {@link ProviderEligibilityChanged}. The Ethiopian seed skill {@code cleaner} has the illustrative
 * levels level-1 to level-3.
 */
@IntegrationTest
@RecordApplicationEvents
class ProviderCertificationsIntegrationTest {

	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final String SKILL = "cleaner";

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	ApplicationEvents events;

	@Autowired
	ProviderCertifications certifications;

	@Autowired
	ProviderPipelineService pipeline;

	@Autowired
	PlatformTransactionManager transactionManager;

	ProviderFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new ProviderFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void anAwardAddsOrRaisesTheLevelAndNeverLowersIt() {
		// ACTIVE, so the change is announced to assignment (an applicant is eligible for nothing).
		UUID id = this.fixtures.active().id();
		long before = this.fixtures.lockVersion(id);

		assertThat(raise(id, "level-2")).isTrue();
		assertThat(levelOf(id)).isEqualTo("level-2");
		assertThat(this.fixtures.lockVersion(id)).isGreaterThan(before);
		assertThat(this.events.stream(ProviderEligibilityChanged.class)
			.filter(event -> event.providerId().equals(id))
			.count()).isEqualTo(1);
		assertThat(this.fixtures.jdbc.sql("select count(*) from audit_log where action = :action and target_id = :id")
			.param("action", ProviderCertifications.LEVEL_APPLIED_ACTION)
			.param("id", id.toString())
			.query(Long.class)
			.single()).isEqualTo(1);

		assertThat(raise(id, "level-1")).isFalse();
		assertThat(raise(id, "level-2")).isFalse();
		assertThat(levelOf(id)).isEqualTo("level-2");
		assertThat(raise(id, "level-3")).isTrue();
		assertThat(levelOf(id)).isEqualTo("level-3");
	}

	@Test
	void anAwardRaisesAHeldSkillWithoutALevelAndAddsNoSkillToAClosedRecord() {
		UUID held = this.fixtures.applicant().id();
		inEthiopia(() -> this.pipeline.replaceSkills(held, this.fixtures.lockVersion(held),
				List.of(new SkillEntry(SKILL, null)), null, STAFF, ALL));
		assertThat(raise(held, "level-1")).isTrue();
		assertThat(levelOf(held)).isEqualTo("level-1");

		UUID closed = this.fixtures.applicant().id();
		this.fixtures.forceStatus(closed, ProviderStatus.APPLICATION_CLOSED);
		assertThat(raise(closed, "level-1")).isFalse();
		assertThat(inEthiopia(() -> this.fixtures.providers.get(closed, ALL, STAFF)).skills()).isEmpty();
	}

	@Test
	void anEndedAwardLowersTheLevelWhateverTheRecordsStatusAndNeverRaisesItOrAddsASkill() {
		UUID id = this.fixtures.applicant().id();
		raise(id, "level-2");

		// Never raised (Q7: a level staff lowered stays lowered).
		assertThat(lower(id, "level-3")).isFalse();
		assertThat(lower(id, "level-2")).isFalse();
		assertThat(levelOf(id)).isEqualTo("level-2");
		assertThat(lower(id, "level-1")).isTrue();
		assertThat(levelOf(id)).isEqualTo("level-1");

		this.fixtures.forceStatus(id, ProviderStatus.APPLICATION_CLOSED);
		assertThat(lower(id, null)).isTrue();
		assertThat(levelOf(id)).isNull();
		assertThat(lower(id, null)).isFalse();
		assertThat(lower(id, "level-1")).isFalse();
		assertThat(levelOf(id)).isNull();

		// No skill is added, to an open record or a closed one.
		UUID none = this.fixtures.applicant().id();
		assertThat(lower(none, null)).isFalse();
		assertThat(lower(none, "level-1")).isFalse();
		assertThat(inEthiopia(() -> this.fixtures.providers.get(none, ALL, STAFF)).skills()).isEmpty();
		UUID closed = this.fixtures.applicant().id();
		this.fixtures.forceStatus(closed, ProviderStatus.APPLICATION_CLOSED);
		assertThat(lower(closed, "level-2")).isFalse();
		assertThat(inEthiopia(() -> this.fixtures.providers.get(closed, ALL, STAFF)).skills()).isEmpty();
	}

	@Test
	void levelsAndSkillsMustBeTheMarketsAndAMarketAndTransactionAreRequired() {
		UUID id = this.fixtures.applicant().id();

		assertThatThrownBy(() -> raise(id, "level-9")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> lower(id, "level-9")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> inTransaction(
				() -> this.certifications.raiseTrainingLevel(id, "no-such-skill", "level-1", UuidV7.next())))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> raise(UuidV7.next(), "level-1")).isInstanceOf(ProviderNotFoundException.class);
		assertThat(levelOf(id)).isNull();

		TransactionTemplate transactions = new TransactionTemplate(this.transactionManager);
		assertThatThrownBy(() -> transactions
			.execute(status -> this.certifications.raiseTrainingLevel(id, SKILL, "level-1", UuidV7.next())))
			.isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> transactions
			.execute(status -> this.certifications.lowerTrainingLevel(id, SKILL, null, UuidV7.next())))
			.isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> inEthiopia(
				() -> this.certifications.raiseTrainingLevel(id, SKILL, "level-1", UuidV7.next())))
			.isInstanceOf(IllegalTransactionStateException.class);
	}

	private boolean raise(UUID providerId, String levelCode) {
		return inTransaction(() -> this.certifications.raiseTrainingLevel(providerId, SKILL, levelCode, UuidV7.next()));
	}

	private boolean lower(UUID providerId, @Nullable String ceiling) {
		return inTransaction(() -> this.certifications.lowerTrainingLevel(providerId, SKILL, ceiling, UuidV7.next()));
	}

	private <T> T inTransaction(Supplier<T> work) {
		TransactionTemplate transactions = new TransactionTemplate(this.transactionManager);
		return inEthiopia(() -> transactions.execute(status -> work.get()));
	}

	private @Nullable String levelOf(UUID providerId) {
		return inEthiopia(() -> this.fixtures.providers.get(providerId, ALL, STAFF))
			.skills()
			.stream()
			.filter(skill -> skill.code().equals(SKILL))
			.findFirst()
			.map(ProviderSkillView::certificationLevel)
			.orElse(null);
	}

}
