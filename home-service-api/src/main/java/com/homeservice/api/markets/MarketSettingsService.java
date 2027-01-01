package com.homeservice.api.markets;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigApprovalDeniedException;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionNotEditableException;
import com.homeservice.api.administration.versioning.ConfigVersionNotFoundException;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.administration.versioning.InvalidConfigContentException;
import com.homeservice.api.markets.MarketSetupException.InputError;
import com.homeservice.api.markets.persistence.LanguageEntity;
import com.homeservice.api.markets.persistence.MarketEntity;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The settings sections of the current market and their versions (markets.yaml, SETTINGS SECTIONS
 * AND VERSIONS), on P0.20's {@link ConfigVersions}: config type {@code markets.<section>}, key
 * {@code default}. The lifecycle, its status history and the audit of publication, submission,
 * approval, rejection and archiving are P0.20's; this service decides what the markets module
 * adds:
 * <ul>
 * <li><b>Lock order.</b> Every write takes the market row FOR SHARE first ({@link MarketRowLocks}),
 * decides under it whether the market is DRAFT or LIVE, and only then changes a version (P0.20
 * locks the key and the version's row), with the audit last.</li>
 * <li><b>Approval (Q4, decided).</b> On a LIVE market, {@link MarketSettingsSection#approvalRequired}
 * sections are published only through submission and a checker's decision: a direct publication is
 * 409 {@code config-approval-required}; on any other section a submission is 409
 * {@code config-version-state-conflict}. The checker holds {@value MarketSetupAccess#APPROVE_SETTINGS}
 * and is not a maker of the version (403), which is checked here because P0.20's provisional
 * approval authority lets any non-maker approve.</li>
 * <li><b>Content.</b> Validated against the market by {@link MarketSettingsRules}; the sections that
 * are not validated yet are refused fail-closed (422 {@code not_supported}).</li>
 * <li><b>lockVersion.</b> The draft's revision plus the number of status changes since its
 * creation, so it changes with every change; a stale one is 409 {@code concurrent-change}.</li>
 * </ul>
 * Permissions as {@link MarketSetupAccess}: reading needs {@code markets.view-setup} (or the owner
 * account while the market has a PENDING go-live request); every write needs it too.
 */
@Service
public class MarketSettingsService {

	private static final String NO_SECTION = "No settings section of this market has this code.";

	private static final String NO_VERSION = "No version of this section has this ID.";

	private static final String NOT_A_DRAFT = "Only a draft version can be changed.";

	private static final String INVALID = "The settings are not acceptable.";

	/**
	 * ILLUSTRATIVE: the most errors one 422 lists, so a very long content cannot make a very long
	 * answer. Fixing the content's first errors shows the next ones.
	 */
	static final int MAX_ERRORS = 100;

	private final MarketRepository markets;

	private final MarketSettingsTypes types;

	private final MarketSettingsRules rules;

	private final MarketSetupAccess access;

	private final MarketRowLocks locks;

	private final MarketSetupIdempotency idempotency;

	private final ConfigVersions versions;

	private final AuditLog audit;

	private final JdbcClient jdbc;

	private final java.time.Clock clock;

	private final TransactionTemplate transactions;

	MarketSettingsService(MarketRepository markets, MarketSettingsTypes types, MarketSettingsRules rules,
			MarketSetupAccess access, MarketRowLocks locks, MarketSetupIdempotency idempotency, ConfigVersions versions,
			AuditLog audit, JdbcClient jdbc, java.time.Clock clock, TransactionTemplate transactions) {
		this.markets = markets;
		this.types = types;
		this.rules = rules;
		this.access = access;
		this.locks = locks;
		this.idempotency = idempotency;
		this.versions = versions;
		this.audit = audit;
		this.jdbc = jdbc;
		this.clock = clock;
		this.transactions = transactions;
	}

	// --- reads ---

	/** Every section of the current market, in the order Admin shows them (getAdminMarketSettings). */
	@Transactional(readOnly = true)
	public MarketSettingsView settings() {
		MarketEntity market = readable();
		MarketStatus status = MarketStatus.of(market.isActive());
		Instant now = this.clock.instant();
		List<MarketSettingsView.Section> sections = new ArrayList<>();
		for (MarketSettingsSection section : MarketSettingsSection.values()) {
			ConfigType type = this.types.of(section);
			List<ConfigVersion> history = this.versions.history(type, MarketSetupConfiguration.KEY);
			Optional<UUID> inEffect = inEffect(type, now);
			MarketSettingsView.Version current = history.stream()
				.filter(version -> inEffect.isPresent() && version.id().equals(inEffect.get()))
				.findFirst()
				.map(version -> view(version, section, true))
				.orElse(null);
			MarketSettingsView.Version open = history.stream()
				.filter(version -> version.status() == Status.DRAFT || version.status() == Status.PENDING_APPROVAL)
				.findFirst()
				.map(version -> view(version, section, false))
				.orElse(null);
			List<MarketSettingsView.Version> scheduled = history.stream()
				.filter(version -> version.scheduledAt(now))
				.sorted(Comparator.comparing(version -> Objects.requireNonNull(version.effectiveFrom())))
				.map(version -> view(version, section, false))
				.toList();
			sections.add(new MarketSettingsView.Section(section.code(), MarketSettingsSection.OWNER_MODULE,
					section.requiredForGoLive(), section.approvalRequired(status), current, open, scheduled));
		}
		return new MarketSettingsView(market.getCode(), status, sections);
	}

	/** Every version of the section, newest first (listAdminMarketSettingsVersions). */
	@Transactional(readOnly = true)
	public List<MarketSettingsView.Version> versions(String sectionCode) {
		readable();
		MarketSettingsSection section = section(sectionCode);
		ConfigType type = this.types.of(section);
		Optional<UUID> inEffect = inEffect(type, this.clock.instant());
		return this.versions.history(type, MarketSetupConfiguration.KEY)
			.reversed()
			.stream()
			.map(version -> view(version, section, inEffect.map(version.id()::equals).orElse(false)))
			.toList();
	}

	/** One version of the section, with its content (getAdminMarketSettingsVersion). */
	@Transactional(readOnly = true)
	public MarketSettingsView.Version version(String sectionCode, UUID versionId) {
		readable();
		MarketSettingsSection section = section(sectionCode);
		ConfigType type = this.types.of(section);
		ConfigVersion version = this.versions.find(type, versionId)
			.orElseThrow(() -> MarketSetupException.notFound(NO_VERSION));
		return view(version, section, inEffect(type, this.clock.instant()).map(version.id()::equals).orElse(false));
	}

	// --- writes ---

	/**
	 * Starts the next version of the section as a DRAFT with this content
	 * (createAdminMarketSettingsDraft).
	 * @return the new version's ID, or the one an earlier call with the same Idempotency-Key made
	 */
	public UUID createDraft(String sectionCode, MarketSettingsContent content, @Nullable String changeSummary,
			IdempotentCall call) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		MarketSetupIdempotency.Claim claim = claim(staff, "createAdminMarketSettingsDraft", call);
		return this.idempotency.execute(claim, () -> write(() -> {
			MarketEntity market = this.locks.forShare(marketId);
			Optional<UUID> completed = this.idempotency.completed(claim);
			if (completed.isPresent()) {
				return completed.get();
			}
			MarketStatus status = MarketStatus.of(market.isActive());
			this.access.require(status, MarketSetupAccess.MANAGE_SETUP, MarketSetupAccess.VIEW_SETUP);
			MarketSettingsSection section = section(sectionCode);
			requireAcceptable(section, content, market);
			ConfigType type = this.types.of(section);
			ConfigVersion draft = translated(() -> this.versions.createDraft(type, MarketSetupConfiguration.KEY,
					ConfigContent.from(content), changeSummary, action(staff)), MarketSetupException::configVersionConflict);
			this.idempotency.record(claim, draft.id(), marketId);
			appendAudit(staff, "config.version.created", draft);
			return draft.id();
		}));
	}

	/** Replaces a DRAFT's content and change summary (updateAdminMarketSettingsDraft). */
	public void updateDraft(String sectionCode, UUID versionId, long lockVersion, MarketSettingsContent content,
			@Nullable String changeSummary) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		write(() -> {
			MarketEntity market = this.locks.forShare(marketId);
			this.access.require(MarketStatus.of(market.isActive()), MarketSetupAccess.MANAGE_SETUP,
					MarketSetupAccess.VIEW_SETUP);
			MarketSettingsSection section = section(sectionCode);
			ConfigType type = this.types.of(section);
			ConfigVersion version = current(type, versionId, lockVersion);
			requireStatus(version, Status.DRAFT, NOT_A_DRAFT);
			requireAcceptable(section, content, market);
			translated(() -> this.versions.updateDraft(type, versionId, version.revision(), ConfigContent.from(content),
					changeSummary, action(staff)), MarketSetupException::concurrentChange);
			return versionId;
		});
	}

	/**
	 * Publishes a DRAFT, in effect from {@code effectiveFrom} or now (publishAdminMarketSettingsVersion).
	 * Refused for a section that needs approval now (Q4).
	 */
	public void publish(String sectionCode, UUID versionId, long lockVersion, @Nullable Instant effectiveFrom,
			IdempotentCall call) {
		transition("publishAdminMarketSettingsVersion", sectionCode, versionId, lockVersion, call,
				MarketSetupAccess.PUBLISH_SETTINGS, (context, version) -> {
					requireStatus(version, Status.DRAFT, NOT_A_DRAFT);
					if (context.section().approvalRequired(context.status())) {
						throw MarketSetupException.configApprovalRequired();
					}
					requireAcceptable(context.section(), version, context.market());
					requireEffectiveTime(context.type(), effectiveFrom, "/effectiveFrom");
					return () -> notInThePast(
							() -> this.versions.publish(context.type(), versionId, effectiveFrom, context.action()), effectiveFrom,
							this.clock);
				});
	}

	/**
	 * Sends a DRAFT for approval, asking for {@code effectiveFrom} or the time of approval
	 * (submitAdminMarketSettingsVersion). Only for a section that needs approval now (Q4).
	 */
	public void submit(String sectionCode, UUID versionId, long lockVersion, @Nullable Instant effectiveFrom,
			@Nullable String note, IdempotentCall call) {
		transition("submitAdminMarketSettingsVersion", sectionCode, versionId, lockVersion, call,
				MarketSetupAccess.PUBLISH_SETTINGS, (context, version) -> {
					requireStatus(version, Status.DRAFT, NOT_A_DRAFT);
					if (!context.section().approvalRequired(context.status())) {
						throw MarketSetupException.configVersionStateConflict(
								"This section does not need approval now: publish the version instead.");
					}
					requireAcceptable(context.section(), version, context.market());
					if (effectiveFrom != null) {
						requireEffectiveTime(context.type(), effectiveFrom, "/effectiveFrom");
					}
					ConfigAction action = (note != null) ? context.action().because(note) : context.action();
					return () -> notInThePast(
							() -> this.versions.submitForApproval(context.type(), versionId, effectiveFrom, action),
							effectiveFrom, this.clock);
				});
	}

	/**
	 * The checker's decision on a version awaiting approval (decideAdminMarketSettingsVersion):
	 * APPROVE publishes it, REJECT (with a reason) refuses it. The checker holds
	 * {@value MarketSetupAccess#APPROVE_SETTINGS} and is not one of its makers.
	 */
	public void decide(String sectionCode, UUID versionId, long lockVersion, boolean approve, @Nullable String reason,
			IdempotentCall call) {
		if (!approve && reason == null) {
			throw new IllegalArgumentException("A rejection has a reason");
		}
		transition("decideAdminMarketSettingsVersion", sectionCode, versionId, lockVersion, call,
				MarketSetupAccess.APPROVE_SETTINGS, (context, version) -> {
					requireStatus(version, Status.PENDING_APPROVAL, "Only a version awaiting approval can be decided.");
					// Maker-checker: nobody decides a version they made (its creator, an editor or its
					// submitter), whether they approve or reject it.
					if (this.versions.makers(context.type(), versionId).contains(context.action().actor())) {
						throw MarketSetupException.permissionDenied();
					}
					ConfigAction action = (reason != null) ? context.action().because(reason) : context.action();
					if (!approve) {
						return () -> this.versions.reject(context.type(), versionId, action);
					}
					Instant requested = version.requestedEffectiveFrom();
					if (requested != null && requested.isBefore(this.clock.instant())) {
						throw MarketSetupException.invalid(INVALID, "/decision", "effective-time-passed");
					}
					requireAcceptable(context.section(), version, context.market());
					requireEffectiveTime(context.type(), requested, "/decision");
					return () -> this.versions.approve(context.type(), versionId, action);
				});
	}

	/** Abandons a DRAFT (discardAdminMarketSettingsDraft). */
	public void discard(String sectionCode, UUID versionId, long lockVersion, @Nullable String reason,
			IdempotentCall call) {
		transition("discardAdminMarketSettingsDraft", sectionCode, versionId, lockVersion, call,
				MarketSetupAccess.MANAGE_SETUP, (context, version) -> {
					requireStatus(version, Status.DRAFT, NOT_A_DRAFT);
					ConfigAction action = (reason != null) ? context.action().because(reason) : context.action();
					return () -> {
						ConfigVersion discarded = this.versions.discard(context.type(), versionId, action);
						appendAudit(context.staff(), "config.version.discarded", discarded);
						return discarded;
					};
				});
	}

	/**
	 * Cancels a PUBLISHED version before it takes effect (cancelAdminMarketSettingsVersion); the
	 * version in effect stays in effect.
	 */
	public void cancel(String sectionCode, UUID versionId, long lockVersion, String reason, IdempotentCall call) {
		transition("cancelAdminMarketSettingsVersion", sectionCode, versionId, lockVersion, call,
				MarketSetupAccess.PUBLISH_SETTINGS, (context, version) -> {
					if (!version.scheduledAt(this.clock.instant())) {
						throw MarketSetupException.configVersionStateConflict(
								"Only a published version that has not taken effect can be cancelled: publish a new one.");
					}
					return () -> this.versions.archive(context.type(), versionId, context.action().because(reason));
				});
	}

	// --- the shape of every status change ---

	/** What a status change decides from, under the market row lock. */
	private record Context(MarketEntity market, MarketStatus status, MarketSettingsSection section, ConfigType type,
			UUID staff, ConfigAction action) {

	}

	@FunctionalInterface
	private interface Change {

		/** Checks the version and returns the P0.20 call that changes it; throws to refuse. */
		Supplier<ConfigVersion> decide(Context context, ConfigVersion version);

	}

	/**
	 * A status change: the market row FOR SHARE, an earlier call with the same key, the permissions,
	 * the version with the caller's lockVersion, the change's own checks, the Idempotency-Key record,
	 * and then P0.20's change (the version, its status history and its audit entry). A change that
	 * found the version changed since its checks is a concurrent change, and nothing of it is kept.
	 */
	private void transition(String operation, String sectionCode, UUID versionId, long lockVersion,
			IdempotentCall call, String permission, Change change) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		MarketSetupIdempotency.Claim claim = claim(staff, operation, call);
		this.idempotency.execute(claim, () -> write(() -> {
			MarketEntity market = this.locks.forShare(marketId);
			Optional<UUID> completed = this.idempotency.completed(claim);
			if (completed.isPresent()) {
				return completed.get();
			}
			MarketStatus status = MarketStatus.of(market.isActive());
			this.access.require(status, permission, MarketSetupAccess.VIEW_SETUP);
			MarketSettingsSection section = section(sectionCode);
			ConfigType type = this.types.of(section);
			ConfigVersion version = current(type, versionId, lockVersion);
			Supplier<ConfigVersion> apply = change.decide(new Context(market, status, section, type, staff, action(staff)),
					version);
			this.idempotency.record(claim, versionId, marketId);
			ConfigVersion changed = translated(apply, MarketSetupException::concurrentChange);
			if (changed.revision() != version.revision()) {
				throw MarketSetupException.concurrentChange();
			}
			return versionId;
		}));
	}

	/** Runs a write in one transaction. */
	private UUID write(Supplier<UUID> work) {
		return Objects.requireNonNull(this.transactions.execute(transaction -> work.get()));
	}

	/**
	 * A P0.20 call, with its refusals answered as the contract's problems; {@code conflict} answers
	 * its {@link ConfigVersionConflictException}.
	 */
	private static ConfigVersion translated(Supplier<ConfigVersion> call, Supplier<MarketSetupException> conflict) {
		try {
			return call.get();
		}
		catch (ConfigVersionConflictException ex) {
			throw conflict.get();
		}
		catch (ConfigVersionNotEditableException ex) {
			throw MarketSetupException.configVersionStateConflict(NOT_A_DRAFT);
		}
		catch (ConfigVersionNotFoundException ex) {
			throw MarketSetupException.notFound(NO_VERSION);
		}
		catch (ConfigApprovalDeniedException ex) {
			throw MarketSetupException.permissionDenied();
		}
		catch (TransitionRejectedException ex) {
			if (ex.reason() == TransitionRejectedException.Reason.GUARD_FAILED
					&& ConfigVersionLifecycle.APPROVER_IS_NOT_MAKER.name().equals(ex.guard())) {
				throw MarketSetupException.permissionDenied();
			}
			throw MarketSetupException.configVersionStateConflict("The version's status does not allow this.");
		}
		catch (InvalidConfigContentException ex) {
			throw MarketSetupException.invalid(INVALID, MarketSettingsRules.AT, "invalid");
		}
	}

	/**
	 * P0.20 checks the effective time again with its own reading of the clock, taken after this
	 * module's check. A time that passed in between is answered like this module's check (422
	 * {@code in_past}), not as a server error.
	 */
	static ConfigVersion notInThePast(Supplier<ConfigVersion> call, @Nullable Instant requested,
			java.time.Clock clock) {
		try {
			return call.get();
		}
		catch (IllegalArgumentException ex) {
			if (requested != null
					&& requested.truncatedTo(java.time.temporal.ChronoUnit.MICROS).isBefore(clock.instant())) {
				throw MarketSetupException.invalid(INVALID, "/effectiveFrom", "in_past");
			}
			throw ex;
		}
	}

	// --- checks ---

	private static MarketSettingsSection section(String code) {
		return MarketSettingsSection.of(code).orElseThrow(() -> MarketSetupException.notFound(NO_SECTION));
	}

	/** The version, which must be of this section, with the caller's lockVersion (409 otherwise). */
	private ConfigVersion current(ConfigType type, UUID versionId, long lockVersion) {
		ConfigVersion version = this.versions.find(type, versionId)
			.orElseThrow(() -> MarketSetupException.notFound(NO_VERSION));
		if (lockVersion(version) != lockVersion) {
			throw MarketSetupException.concurrentChange();
		}
		return version;
	}

	private static void requireStatus(ConfigVersion version, Status status, String detail) {
		if (version.status() != status) {
			throw MarketSetupException.configVersionStateConflict(detail);
		}
	}

	/** The version's stored content, checked again against the market as it is now. */
	private void requireAcceptable(MarketSettingsSection section, ConfigVersion version, MarketEntity market) {
		requireAcceptable(section, version.content().read(MarketSettingsContent.class), market);
	}

	/**
	 * The content is the path's section and acceptable for the market. A section whose content is
	 * not validated yet is refused fail-closed (422 {@code not_supported}) until P1.Y1-2b builds its
	 * validation.
	 */
	private void requireAcceptable(MarketSettingsSection section, MarketSettingsContent content, MarketEntity market) {
		if (!section.code().equals(content.section())) {
			throw MarketSetupException.invalid(INVALID, MarketSettingsRules.AT + "/section", "section_mismatch");
		}
		if (!section.validated()) {
			throw MarketSetupException.invalid(INVALID, MarketSettingsRules.AT + "/section", "not_supported");
		}
		List<InputError> problems = this.rules.problems(content, rulesMarket(market));
		if (!problems.isEmpty()) {
			throw MarketSetupException.invalid(INVALID, problems.subList(0, Math.min(problems.size(), MAX_ERRORS)));
		}
	}

	/**
	 * A publication takes effect at {@code requested}, or now if null: never in the past (422
	 * {@code in_past}), and never before a version already published to take effect later (422
	 * {@code before_scheduled}: cancel that one first), so the version in effect is always the
	 * latest published.
	 */
	private void requireEffectiveTime(ConfigType type, @Nullable Instant requested, String pointer) {
		Instant now = this.clock.instant();
		if (requested != null && requested.isBefore(now)) {
			throw MarketSetupException.invalid(INVALID, pointer, "in_past");
		}
		Instant effective = (requested != null) ? requested : now;
		boolean scheduledLater = this.versions.history(type, MarketSetupConfiguration.KEY)
			.stream()
			.anyMatch(version -> version.status() == Status.PUBLISHED && version.effectiveFrom() != null
					&& version.effectiveFrom().isAfter(effective));
		if (scheduledLater) {
			throw MarketSetupException.invalid(INVALID, pointer, "before_scheduled");
		}
	}

	private static MarketSettingsRules.Market rulesMarket(MarketEntity market) {
		return new MarketSettingsRules.Market(MarketStatus.of(market.isActive()), market.getName(),
				market.getDefaultCurrency().getCode(), market.getLanguages().stream().map(LanguageEntity::getCode).toList(),
				market.getDefaultLanguage().getCode(), market.getTimeZone().getId());
	}

	/**
	 * The current market, if the caller may read its set-up: {@code markets.view-setup} in it, or the
	 * owner account while it has a PENDING go-live request (read only; markets.yaml GO-LIVE).
	 */
	private MarketEntity readable() {
		UUID marketId = MarketScope.require();
		this.access.staff();
		MarketEntity market = this.markets.findWithConfigurationById(marketId)
			.orElseThrow(() -> MarketSetupException.notFound("No market of this cell has this code."));
		if (!this.access.holds(MarketStatus.of(market.isActive()), MarketSetupAccess.VIEW_SETUP)
				&& !(this.access.isOwnerAccount() && hasPendingGoLiveRequest(marketId))) {
			throw MarketSetupException.permissionDenied();
		}
		return market;
	}

	private boolean hasPendingGoLiveRequest(UUID marketId) {
		return this.jdbc.sql("select count(*) from go_live_requests where market_id = :marketId and status = 'PENDING'")
			.param("marketId", marketId)
			.query(Long.class)
			.single() > 0;
	}

	private Optional<UUID> inEffect(ConfigType type, Instant now) {
		return this.versions.activeAt(type, MarketSetupConfiguration.KEY, now).map(ConfigVersion::id);
	}

	// --- views and audit ---

	/**
	 * The lockVersion the contract shows: the draft's revision (its edits) plus the status changes
	 * since creation. P0.20's lifecycle only moves forward (DRAFT, then PENDING_APPROVAL, then
	 * PUBLISHED, then ARCHIVED; or a final REJECTED or DISCARDED), so the status and whether it was
	 * submitted say how many there were.
	 */
	static long lockVersion(ConfigVersion version) {
		return version.revision() + statusChanges(version.status(), version.submittedAt() != null);
	}

	/** The status changes a version in this status has had since it was created. */
	static int statusChanges(Status status, boolean submitted) {
		return switch (status) {
			case DRAFT -> 0;
			case PENDING_APPROVAL, DISCARDED -> 1;
			case PUBLISHED -> submitted ? 2 : 1;
			case REJECTED -> 2;
			case ARCHIVED -> submitted ? 3 : 2;
		};
	}

	private static MarketSettingsView.Version view(ConfigVersion version, MarketSettingsSection section,
			boolean inEffect) {
		MarketSettingsContent content = version.content().read(MarketSettingsContent.class);
		return new MarketSettingsView.Version(version.number(), version.id(), section.code(), version.ref().toString(),
				version.status(), lockVersion(version), inEffect, version.effectiveFrom(),
				version.requestedEffectiveFrom(), version.changeSummary(), version.content().hash(),
				staffId(version.createdBy()), version.createdAt(), version.updatedAt(), staffId(version.submittedBy()),
				version.submittedAt(), staffId(version.publishedBy()), version.publishedAt(), version.closedReason(),
				content, MarketSettingsReferences.of(content));
	}

	private static @Nullable UUID staffId(@Nullable Actor actor) {
		return (actor != null && actor.type() == ActorType.STAFF) ? UUID.fromString(actor.id()) : null;
	}

	private static ConfigAction action(UUID staff) {
		return ConfigAction.by(Actor.staff(staff.toString()), MarketSetupService.SOURCE);
	}

	private static MarketSetupIdempotency.Claim claim(UUID staff, String operation, IdempotentCall call) {
		return new MarketSetupIdempotency.Claim(staff, operation, call.key(), call.requestHash());
	}

	/**
	 * The audit entries P0.20 does not write itself (creation and discard), under its record type so
	 * a version's entries are together: the section, number and content hash, never free text.
	 */
	private void appendAudit(UUID staff, String action, ConfigVersion version) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("type", version.type());
		details.put("key", version.key());
		details.put("versionNumber", version.number());
		details.put("contentHash", version.content().hash());
		details.put("status", version.status().name());
		this.audit.append(new AuditRecord(Actor.staff(staff.toString()), action, ConfigVersionLifecycle.RECORD_TYPE,
				version.id().toString(), version.marketId(), details));
	}

}
