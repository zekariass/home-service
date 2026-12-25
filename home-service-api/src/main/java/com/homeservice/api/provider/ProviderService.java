package com.homeservice.api.provider;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.markets.CoverageService;
import com.homeservice.api.markets.CoverageZoneView;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.provider.ProviderInvalidInputException.InputError;
import com.homeservice.api.provider.ProviderLifecycle.Event;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.ProviderQueries;
import com.homeservice.api.provider.persistence.ProviderQueries.ProviderFilter;
import com.homeservice.api.provider.persistence.ProviderRepository;
import com.homeservice.api.provider.persistence.ProviderZoneEntity;
import com.homeservice.api.provider.persistence.ProviderZoneRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.reference.ReferenceCodeFormat;
import com.homeservice.api.shared.reference.ReferenceCodeGenerator;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.storage.FileStorageService;

/**
 * Provider records (Design §7.2, §7.3, §9.1): recording an application, reading and changing a
 * record, the staff lists and search, the audited home location, and the status changes other
 * than activation (suspension, reinstatement, offboarding, closing an application). Works in the
 * caller's market scope; every staff action takes the caller's {@link ProviderAccess}, which
 * decides what responses withhold.
 */
@Service
public class ProviderService {

	private static final Logger log = LoggerFactory.getLogger(ProviderService.class);

	/** The unique index on the phone numbers of open records (V20261225_1200). */
	static final String OPEN_PHONE_NUMBER_CONSTRAINT = "providers_open_phone_number";

	static final ReferenceCodeFormat REFERENCE_FORMAT = ReferenceCodeFormat.withPrefix("PV");

	/** The statuses a list shows when none is asked for. */
	static final Set<ProviderStatus> DEFAULT_LIST_STATUSES = EnumSet.of(ProviderStatus.APPLICANT,
			ProviderStatus.ACTIVE, ProviderStatus.SUSPENDED);

	private final ProviderRepository providers;

	private final ProviderZoneRepository zones;

	private final ProviderQueries queries;

	private final ProviderRecords records;

	private final ProviderTransitions transitions;

	private final CoverageService coverage;

	private final ReferenceCodeGenerator references;

	private final FileStorageService storage;

	private final TransactionTemplate transactions;

	ProviderService(ProviderRepository providers, ProviderZoneRepository zones,
			ProviderQueries queries, ProviderRecords records, ProviderTransitions transitions,
			CoverageService coverage, ReferenceCodeGenerator references, FileStorageService storage,
			PlatformTransactionManager transactionManager) {
		this.providers = providers;
		this.zones = zones;
		this.queries = queries;
		this.records = records;
		this.transitions = transitions;
		this.coverage = coverage;
		this.references = references;
		this.storage = storage;
		this.transactions = new TransactionTemplate(transactionManager);
	}

	/**
	 * Records an application staff took (Design §7.3 step 1): APPLICANT, with APPLICATION recorded
	 * PASSED by the system.
	 * @throws ProviderDuplicateException if another open record of the market has the phone number
	 * @throws ProviderInvalidInputException for a category or zone the market does not have
	 */
	@Transactional
	public ProviderView create(NewProvider input, Actor actor, ProviderAccess access) {
		List<InputError> errors = new ArrayList<>();
		checkCategories(input.appliedCategoryCodes(), "/appliedCategoryCodes", errors);
		checkZones(input.preferredZoneIds(), "/preferredZoneIds", errors);
		throwIfAny(errors);
		if (this.providers.existsOpenWithPhoneNumber(input.phoneNumber(), new UUID(0, 0))) {
			throw new ProviderDuplicateException();
		}
		ProviderActor creator = ProviderActor.of(actor);
		String reference = this.references.next(REFERENCE_FORMAT, code -> this.providers.existsByReference(code.value()))
			.value();
		ProviderEntity provider = saveChecked(new ProviderEntity(reference, input.applicationChannel(),
				input.fullName(), input.firstName(), input.phoneNumber(), input.languages(), input.yearsOfExperience(),
				distinct(input.appliedCategoryCodes()), input.note(), creator, this.records.now()));
		if (input.homeLocation() != null) {
			moveHome(provider, input.homeLocation());
		}
		for (UUID zoneId : distinct(input.preferredZoneIds())) {
			this.zones.save(new ProviderZoneEntity(provider.id(), ProviderZoneEntity.Kind.PREFERRED, zoneId));
		}
		this.records.recordCreated(ProviderLifecycle.RECORD_TYPE, provider.id(), ProviderStatus.APPLICANT, "create",
				actor, ProviderRecords.STAFF_SOURCE, null);
		this.transitions.systemPass(provider, PipelineStage.APPLICATION);
		this.records.refreshCurrentStage(provider);
		this.records.flush();
		return this.records.view(provider, access, actor);
	}

	/**
	 * The record, under the withholding rules. A response with vetting details is recorded in the
	 * AuditLog as {@code viewer}'s access.
	 */
	@Transactional
	public ProviderView get(UUID providerId, ProviderAccess access, Actor viewer) {
		return this.records.view(this.records.find(providerId), access, viewer);
	}

	/**
	 * A page of the market's providers, newest first. The filters carry no personal data.
	 * @throws ProviderActionForbiddenException without the vetting permission, for a {@code stage}
	 * that is a vetting stage or comes after one (Q25, {@link PipelineStage#revealsVettingProgress})
	 */
	@Transactional(readOnly = true)
	public ProviderPage list(@Nullable Collection<ProviderStatus> statuses, @Nullable PipelineStage stage,
			@Nullable String categoryCode, @Nullable String skillCode, @Nullable UUID zoneId,
			@Nullable String reference, @Nullable String cursor, int limit, ProviderAccess access) {
		if (stage != null && stage.revealsVettingProgress() && !access.viewVettingDetails()) {
			throw new ProviderActionForbiddenException("provider.view-vetting-details");
		}
		Collection<ProviderStatus> shown = (statuses == null || statuses.isEmpty()) ? DEFAULT_LIST_STATUSES : statuses;
		List<UUID> ids = this.queries.findProviderIds(
				new ProviderFilter(shown, stage, categoryCode, skillCode, zoneId, reference), decodeCursor(cursor),
				limit + 1);
		return page(ids, limit, access);
	}

	/**
	 * Providers whose phone number is {@code phoneNumber} or whose full name contains
	 * {@code namePart}. Recorded in the AuditLog with how many were found, and of the search only
	 * the phone number masked to its last two digits.
	 * OPEN-QUESTION (P1.B0-C, Q21; https://github.com/zekariass/home-service/pull/44): what the
	 * audit entry keeps of a search is not settled. Placeholder: the masked number, nothing of the
	 * name but that one was searched for.
	 */
	@Transactional
	public ProviderPage search(@Nullable String phoneNumber, @Nullable String namePart,
			@Nullable Collection<ProviderStatus> statuses, @Nullable String cursor, int limit, ProviderAccess access,
			Actor viewer) {
		List<UUID> ids = this.queries.searchProviderIds(phoneNumber, namePart,
				(statuses == null || statuses.isEmpty()) ? null : statuses, decodeCursor(cursor), limit + 1);
		ProviderPage page = page(ids, limit, access);
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("found", page.items().size());
		if (phoneNumber != null) {
			details.put("phoneNumber", maskPhoneNumber(phoneNumber));
		}
		details.put("byName", namePart != null);
		this.records.recordAction(viewer, "provider.providers.searched", "provider.search", UuidV7.next(), details);
		return page;
	}

	static String maskPhoneNumber(String phoneNumber) {
		int keep = Math.min(2, phoneNumber.length());
		return "*".repeat(phoneNumber.length() - keep) + phoneNumber.substring(phoneNumber.length() - keep);
	}

	private ProviderPage page(List<UUID> ids, int limit, ProviderAccess access) {
		boolean more = ids.size() > limit;
		List<UUID> shown = more ? ids.subList(0, limit) : ids;
		String next = more ? encodeCursor(shown.get(shown.size() - 1)) : null;
		return new ProviderPage(this.records.summaries(shown, access), next);
	}

	static String encodeCursor(UUID lastId) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(lastId.toString().getBytes(StandardCharsets.UTF_8));
	}

	static @Nullable UUID decodeCursor(@Nullable String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return null;
		}
		try {
			return UUID.fromString(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8));
		}
		catch (IllegalArgumentException ex) {
			throw new InvalidCursorException();
		}
	}

	/**
	 * Changes the fields given and keeps the others (provider.yaml AdminProviderChanges). Not for
	 * closed or offboarded records (409). Recorded in the AuditLog with the names of the fields
	 * changed, never their values, and the reason given.
	 */
	@Transactional
	public ProviderView update(UUID providerId, ProviderChanges changes, Actor actor, ProviderAccess access) {
		ProviderEntity provider = this.records.lockForChange(providerId, changes.lockVersion());
		if (!provider.getStatus().isOpen()) {
			throw new ProviderStateConflictException("The record is " + provider.getStatus());
		}
		List<InputError> errors = new ArrayList<>();
		if (provider.getStatus() != ProviderStatus.APPLICANT && changes.reason() == null) {
			errors.add(new InputError("/reason", "reason_required"));
		}
		if (changes.appliedCategoryCodes() != null) {
			checkCategories(changes.appliedCategoryCodes(), "/appliedCategoryCodes", errors);
		}
		if (changes.preferredZoneIds() != null) {
			checkZones(changes.preferredZoneIds(), "/preferredZoneIds", errors);
		}
		if (changes.coverageZoneIds() != null) {
			checkZones(changes.coverageZoneIds(), "/coverageZoneIds", errors);
		}
		throwIfAny(errors);
		List<String> changed = new ArrayList<>();
		if (changes.phoneNumber() != null && !changes.phoneNumber().equals(provider.getPhoneNumber())) {
			if (provider.getAccountId() != null) {
				throw new ProviderStateConflictException("The record is linked to an account");
			}
			if (this.providers.existsOpenWithPhoneNumber(changes.phoneNumber(), provider.id())) {
				throw new ProviderDuplicateException();
			}
			provider.changePhoneNumber(changes.phoneNumber());
			saveChecked(provider);
			changed.add("phoneNumber");
		}
		if (changes.fullName() != null || changes.firstName() != null) {
			provider.rename(Objects.requireNonNullElse(changes.fullName(), provider.getFullName()),
					Objects.requireNonNullElse(changes.firstName(), provider.getFirstName()));
			if (changes.fullName() != null) {
				changed.add("fullName");
			}
			if (changes.firstName() != null) {
				changed.add("firstName");
			}
		}
		if (changes.languages() != null) {
			provider.changeLanguages(distinct(changes.languages()));
			changed.add("languages");
		}
		if (changes.yearsOfExperience() != null) {
			provider.changeYearsOfExperience(changes.yearsOfExperience().orElse(null));
			changed.add("yearsOfExperience");
		}
		if (changes.appliedCategoryCodes() != null) {
			provider.changeAppliedCategories(distinct(changes.appliedCategoryCodes()));
			changed.add("appliedCategoryCodes");
		}
		if (changes.preferredZoneIds() != null) {
			replaceZones(provider.id(), ProviderZoneEntity.Kind.PREFERRED, changes.preferredZoneIds());
			changed.add("preferredZoneIds");
		}
		if (changes.coverageZoneIds() != null) {
			replaceZones(provider.id(), ProviderZoneEntity.Kind.COVERAGE, changes.coverageZoneIds());
			changed.add("coverageZoneIds");
		}
		if (changes.homeLocation() != null) {
			if (changes.homeLocation().isPresent()) {
				moveHome(provider, changes.homeLocation().get());
			}
			else {
				provider.removeHome();
			}
			changed.add("homeLocation");
		}
		this.records.refreshCurrentStage(provider);
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("fields", changed);
		if (changes.reason() != null) {
			details.put("reason", changes.reason());
		}
		this.records.recordAction(actor, "provider.record.changed", ProviderLifecycle.RECORD_TYPE, provider.id(),
				details);
		this.records.flush();
		return this.records.view(provider, access, actor);
	}

	/**
	 * The signed-in provider's changes to their own record (provider.yaml MyProviderProfileChanges).
	 * Recorded in the AuditLog with the names of the fields changed, never their values.
	 * OPEN-QUESTION (P1.B0-C, Q9; https://github.com/zekariass/home-service/pull/44): what a provider
	 * may change themselves is not settled. Placeholder, the contract's: languages, preferred zones
	 * and the home location while the record is open; names, years of experience and applied
	 * categories only while APPLICANT (409 otherwise); everything else through staff.
	 */
	@Transactional
	public ProviderView updateOwn(UUID providerId, OwnProfileChanges changes, Actor actor) {
		ProviderEntity provider = this.records.lockForChange(providerId, changes.lockVersion());
		if (!provider.getStatus().isOpen()) {
			throw new ProviderStateConflictException("The record is " + provider.getStatus());
		}
		boolean applicantOnly = changes.fullName() != null || changes.firstName() != null
				|| changes.yearsOfExperience() != null || changes.appliedCategoryCodes() != null;
		if (applicantOnly && provider.getStatus() != ProviderStatus.APPLICANT) {
			throw new ProviderStateConflictException("Only an applicant changes these fields; staff change them later");
		}
		List<InputError> errors = new ArrayList<>();
		if (changes.appliedCategoryCodes() != null) {
			checkCategories(changes.appliedCategoryCodes(), "/appliedCategoryCodes", errors);
		}
		if (changes.preferredZoneIds() != null) {
			checkZones(changes.preferredZoneIds(), "/preferredZoneIds", errors);
		}
		throwIfAny(errors);
		List<String> changed = new ArrayList<>();
		if (changes.fullName() != null || changes.firstName() != null) {
			provider.rename(Objects.requireNonNullElse(changes.fullName(), provider.getFullName()),
					Objects.requireNonNullElse(changes.firstName(), provider.getFirstName()));
			if (changes.fullName() != null) {
				changed.add("fullName");
			}
			if (changes.firstName() != null) {
				changed.add("firstName");
			}
		}
		if (changes.languages() != null) {
			provider.changeLanguages(distinct(changes.languages()));
			changed.add("languages");
		}
		if (changes.yearsOfExperience() != null) {
			provider.changeYearsOfExperience(changes.yearsOfExperience().orElse(null));
			changed.add("yearsOfExperience");
		}
		if (changes.appliedCategoryCodes() != null) {
			provider.changeAppliedCategories(distinct(changes.appliedCategoryCodes()));
			changed.add("appliedCategoryCodes");
		}
		if (changes.preferredZoneIds() != null) {
			replaceZones(provider.id(), ProviderZoneEntity.Kind.PREFERRED, changes.preferredZoneIds());
			changed.add("preferredZoneIds");
		}
		if (changes.homeLocation() != null) {
			if (changes.homeLocation().isPresent()) {
				moveHome(provider, changes.homeLocation().get());
			}
			else {
				provider.removeHome();
			}
			changed.add("homeLocation");
		}
		this.records.refreshCurrentStage(provider);
		this.records.recordAction(actor, "provider.record.changed", ProviderLifecycle.RECORD_TYPE, provider.id(),
				Map.of("fields", changed));
		this.records.flush();
		return this.records.view(provider, ProviderAccess.OWNER, null);
	}

	/**
	 * Saves and flushes the record, answering a concurrent insert or change to the same phone number
	 * (which the exists check before cannot see) with 409, like the check. The database error, which
	 * quotes the number, is not kept as the cause: it must not reach the logs.
	 */
	ProviderEntity saveChecked(ProviderEntity provider) {
		try {
			return this.providers.saveAndFlush(provider);
		}
		catch (DataIntegrityViolationException ex) {
			if (violates(ex, OPEN_PHONE_NUMBER_CONSTRAINT)) {
				throw new ProviderDuplicateException();
			}
			throw ex;
		}
	}

	private static boolean violates(Throwable failure, String constraint) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException violation
					&& constraint.equalsIgnoreCase(violation.getConstraintName())) {
				return true;
			}
		}
		return false;
	}

	private void replaceZones(UUID providerId, ProviderZoneEntity.Kind kind, List<UUID> zoneIds) {
		List<UUID> wanted = distinct(zoneIds);
		List<ProviderZoneEntity> current = this.zones.findByProviderIdOrderByCreatedAtAscIdAsc(providerId)
			.stream()
			.filter(zone -> zone.getKind() == kind)
			.toList();
		Set<UUID> kept = current.stream()
			.map(ProviderZoneEntity::getCoverageZoneId)
			.filter(wanted::contains)
			.collect(Collectors.toSet());
		current.stream().filter(zone -> !kept.contains(zone.getCoverageZoneId())).forEach(this.zones::delete);
		this.zones.flush();
		wanted.stream()
			.filter(zoneId -> !kept.contains(zoneId))
			.forEach(zoneId -> this.zones.save(new ProviderZoneEntity(providerId, kind, zoneId)));
	}

	/** Stores the home location rounded to 6 decimal places (about 0.1 m, Q12), and its zone. */
	private void moveHome(ProviderEntity provider, GeoPoint point) {
		BigDecimal latitude = BigDecimal.valueOf(point.latitude()).setScale(6, RoundingMode.HALF_UP);
		BigDecimal longitude = BigDecimal.valueOf(point.longitude()).setScale(6, RoundingMode.HALF_UP);
		UUID zoneId = this.coverage.findCoveringZone(new GeoPoint(latitude.doubleValue(), longitude.doubleValue()))
			.map(CoverageZoneView::id)
			.orElse(null);
		provider.moveHome(latitude, longitude, zoneId, this.records.now());
	}

	/**
	 * The exact home location (Q12), recorded in the AuditLog as {@code viewer}'s access.
	 * @throws ProviderNotFoundException if the record has none
	 */
	@Transactional
	public HomeLocationView homeLocation(UUID providerId, Actor viewer) {
		ProviderEntity provider = this.records.find(providerId);
		if (!provider.hasHomeLocation()) {
			throw new ProviderNotFoundException("The record has no home location");
		}
		this.records.recordAccess(viewer, "provider.home-location.read", ProviderLifecycle.RECORD_TYPE, providerId,
				Map.of("section", "HOME_LOCATION"));
		return new HomeLocationView(
				new GeoPoint(ProviderRecords.required(provider.getHomeLatitude()).doubleValue(),
						ProviderRecords.required(provider.getHomeLongitude()).doubleValue()),
				provider.getHomeZoneId(), ProviderRecords.required(provider.getHomeLocationUpdatedAt()));
	}

	/** ACTIVE to SUSPENDED, with an internal reason (Design §7.3 step 10). */
	@Transactional
	public ProviderView suspend(UUID providerId, long lockVersion, String reason, Actor actor, ProviderAccess access) {
		return changeStatus(providerId, lockVersion, Event.SUSPEND, reason, actor, access).view();
	}

	/** SUSPENDED to ACTIVE, with an internal reason. Eligibility is checked per service as always. */
	@Transactional
	public ProviderView reinstate(UUID providerId, long lockVersion, String reason, Actor actor,
			ProviderAccess access) {
		return changeStatus(providerId, lockVersion, Event.REINSTATE, reason, actor, access).view();
	}

	/**
	 * ACTIVE or SUSPENDED to OFFBOARDED, final. In the same transaction the open documents are
	 * withdrawn and every document timer is cancelled; their files are deleted from storage after
	 * the commit. Not transactional itself: storage is never called inside a transaction.
	 */
	public ProviderView offboard(UUID providerId, long lockVersion, String reason, Actor actor,
			ProviderAccess access) {
		return endRecord(providerId, lockVersion, Event.OFFBOARD, reason, actor, access);
	}

	/** APPLICANT to APPLICATION_CLOSED, final, handled like {@link #offboard}. */
	public ProviderView closeApplication(UUID providerId, long lockVersion, String reason, Actor actor,
			ProviderAccess access) {
		return endRecord(providerId, lockVersion, Event.CLOSE_APPLICATION, reason, actor, access);
	}

	private ProviderView endRecord(UUID providerId, long lockVersion, Event event, String reason, Actor actor,
			ProviderAccess access) {
		StatusOutcome outcome = Objects.requireNonNull(
				this.transactions.execute(status -> changeStatus(providerId, lockVersion, event, reason, actor, access)));
		for (UUID storedFile : outcome.filesToDelete()) {
			try {
				this.storage.delete(storedFile);
			}
			catch (RuntimeException ex) {
				// The retention job deletes what is left; only the exception class is logged.
				log.warn("Could not delete a file of a withdrawn provider document: {}", ex.getClass().getName());
			}
		}
		return outcome.view();
	}

	private record StatusOutcome(ProviderView view, List<UUID> filesToDelete) {
	}

	private StatusOutcome changeStatus(UUID providerId, long lockVersion, Event event, String reason, Actor actor,
			ProviderAccess access) {
		ProviderEntity provider = this.records.lockForChange(providerId, lockVersion);
		ProviderTransitions.StatusApplied applied = this.transitions.changeStatus(provider, event, actor,
				ProviderLifecycle.Context.READY, ProviderRecords.STAFF_SOURCE, reason);
		TransitionResult<ProviderStatus, Event> result = applied.result();
		this.records.refreshCurrentStage(provider);
		this.records.recordAction(actor, "provider.status." + event.name().toLowerCase(java.util.Locale.ROOT)
			.replace('_', '-'), ProviderLifecycle.RECORD_TYPE, provider.id(), Map.of("from", result.from().name(), "to",
					result.to().name()));
		this.records.flush();
		return new StatusOutcome(this.records.view(provider, access, actor), applied.filesToDelete());
	}

	// Validation

	private void checkCategories(List<String> categoryCodes, String pointer, List<InputError> errors) {
		for (int i = 0; i < categoryCodes.size(); i++) {
			if (!this.records.isActiveCategory(categoryCodes.get(i))) {
				errors.add(new InputError(pointer + "/" + i, "unknown_category"));
			}
		}
	}

	private void checkZones(List<UUID> zoneIds, String pointer, List<InputError> errors) {
		Set<UUID> active = this.coverage.findActiveZones().stream().map(CoverageZoneView::id).collect(Collectors.toSet());
		for (int i = 0; i < zoneIds.size(); i++) {
			if (!active.contains(zoneIds.get(i))) {
				errors.add(new InputError(pointer + "/" + i, "unknown_zone"));
			}
		}
	}

	static void throwIfAny(List<InputError> errors) {
		if (!errors.isEmpty()) {
			throw new ProviderInvalidInputException(errors);
		}
	}

	static <T> List<T> distinct(List<T> values) {
		return values.stream().distinct().toList();
	}

}
