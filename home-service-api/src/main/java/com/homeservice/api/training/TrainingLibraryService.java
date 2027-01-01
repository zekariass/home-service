package com.homeservice.api.training;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.CategoryView;
import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.training.TrainingInvalidInputException.InputError;
import com.homeservice.api.training.TrainingModuleLifecycle.Event;
import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingModuleRepository;
import com.homeservice.api.training.persistence.TrainingModuleVersionEntity;
import com.homeservice.api.training.persistence.TrainingModuleVersionRepository;

/**
 * The module library, for staff in Admin (training.yaml {@code /api/v1/admin/training/modules},
 * P1.T3): modules, their draft, publication as immutable versions, and retirement. Works in the
 * caller's market scope; the caller has checked the staff permissions. Publications and
 * retirements are in the AuditLog, every status change in the status history.
 */
@Service
public class TrainingLibraryService {

	static final String PUBLISHED_ACTION = "training.module.published";

	static final String RETIRED_ACTION = "training.module.retired";

	private final TrainingModuleRepository modules;

	private final TrainingModuleVersionRepository versions;

	private final TrainingRecords records;

	private final MarketService markets;

	private final CatalogueService catalogue;

	private final TrainingTransitions transitions;

	private final CertificationPaths paths;

	TrainingLibraryService(TrainingModuleRepository modules, TrainingModuleVersionRepository versions,
			TrainingRecords records, MarketService markets, CatalogueService catalogue,
			TrainingTransitions transitions, CertificationPaths paths) {
		this.modules = modules;
		this.versions = versions;
		this.records = records;
		this.markets = markets;
		this.catalogue = catalogue;
		this.transitions = transitions;
		this.paths = paths;
	}

	/**
	 * The market's modules by code, optionally only those in the statuses given and of one
	 * category (of the listed content: the current version's, or the draft's before the first
	 * publication). The library is small, so it is filtered in memory.
	 * @throws TrainingInvalidCursorException for a cursor this method did not issue
	 */
	@Transactional(readOnly = true)
	public TrainingModulePage list(@Nullable Collection<TrainingModuleStatus> statuses, @Nullable String categoryCode,
			@Nullable String cursor, int limit) {
		@Nullable String after = decodeCursor(cursor);
		List<TrainingModuleEntity> all = this.modules.findAllByOrderByCodeAsc();
		Map<UUID, TrainingModuleVersionEntity> current = currentVersions(all);
		List<TrainingModuleSummaryView> shown = new ArrayList<>();
		for (TrainingModuleEntity module : all) {
			if ((statuses != null && !statuses.contains(module.getStatus()))
					|| (after != null && module.getCode().compareTo(after) <= 0)) {
				continue;
			}
			TrainingModuleContent listed = listedContent(module, current.get(module.id()));
			if (categoryCode != null && !listed.categoryCodes().contains(categoryCode)) {
				continue;
			}
			shown.add(TrainingViews.summary(module, listed));
			if (shown.size() > limit) {
				break;
			}
		}
		boolean more = shown.size() > limit;
		List<TrainingModuleSummaryView> page = more ? shown.subList(0, limit) : shown;
		return new TrainingModulePage(List.copyOf(page), more ? encodeCursor(page.getLast().code()) : null);
	}

	/**
	 * Creates a DRAFT module with an empty draft. The code is unique in the market and never
	 * changes, so a retry never makes a second module.
	 * @throws TrainingModuleCodeTakenException if a module of the market has the code
	 * @throws TrainingInvalidInputException for a category or language that is not the market's
	 */
	@Transactional
	public TrainingModuleView create(NewTrainingModule input, Actor actor) {
		Optional<TrainingModuleEntity> existing = this.modules.findByCode(input.code());
		if (existing.isPresent()) {
			throw new TrainingModuleCodeTakenException(existing.get().id());
		}
		List<InputError> errors = new ArrayList<>();
		Set<String> categories = marketCategories();
		for (int i = 0; i < input.categoryCodes().size(); i++) {
			if (!categories.contains(input.categoryCodes().get(i))) {
				errors.add(new InputError("/categoryCodes/" + i, "unknown_category"));
			}
		}
		Set<String> languages = marketLanguages();
		for (int i = 0; i < input.names().size(); i++) {
			if (!languages.contains(input.names().get(i).language())) {
				errors.add(new InputError("/names/" + i + "/language", "unknown_language"));
			}
		}
		TrainingInvalidInputException.throwIfAny("The module is not acceptable.", errors);
		TrainingModuleContent draft = TrainingModuleContent.empty(input.names(), input.categoryCodes(),
				input.practicalSignOffRequired());
		TrainingModuleEntity module = this.modules.saveAndFlush(
				new TrainingModuleEntity(input.code(), ContentCodec.write(draft), TrainingActorView.staffId(actor)));
		this.records.recordCreated(TrainingModuleLifecycle.RECORD_TYPE, module.id(), TrainingModuleStatus.DRAFT,
				TrainingModuleLifecycle.CREATED_EVENT, actor);
		return view(module, List.of());
	}

	/** The ID of the market's module with this code, if there is one. */
	@Transactional(readOnly = true)
	public Optional<UUID> findIdByCode(String code) {
		return this.modules.findByCode(code).map(TrainingModuleEntity::id);
	}

	@Transactional(readOnly = true)
	public TrainingModuleView get(UUID moduleId) {
		TrainingModuleEntity module = find(moduleId);
		return view(module, this.versions.findByModuleIdOrderByVersionNumberDesc(moduleId));
	}

	/**
	 * Replaces the draft; published versions do not change. Accepted incomplete (publication checks
	 * completeness).
	 * @throws TrainingStateConflictException for a RETIRED module
	 * @throws TrainingInvalidInputException for languages, categories or files that are not the
	 * market's or the module's, and for IDs that are not unique
	 */
	@Transactional
	public TrainingModuleView replaceDraft(UUID moduleId, long lockVersion, TrainingModuleContent content,
			Actor actor) {
		TrainingModuleEntity module = lockForChange(moduleId, lockVersion);
		if (module.getStatus() == TrainingModuleStatus.RETIRED) {
			throw new TrainingStateConflictException("The draft of a RETIRED module does not change");
		}
		TrainingInvalidInputException.throwIfAny("The draft is not acceptable.",
				DraftChecks.checkDraft(content, marketLanguages(), marketCategories(), contentFiles(moduleId)));
		String draft = ContentCodec.write(content);
		boolean changed = currentVersion(module).map(version -> !version.getContent().equals(draft)).orElse(true);
		module.replaceDraft(draft, changed);
		this.modules.flush();
		return view(module, this.versions.findByModuleIdOrderByVersionNumberDesc(moduleId));
	}

	/**
	 * Publishes the draft as version {@code currentVersion + 1}, which never changes; the module
	 * becomes PUBLISHED and the draft stays, as a copy of the new version. The pass mark is fixed
	 * into a version with a quiz: the draft's, or the market's setting (Q2). Attempts already
	 * issued keep their version.
	 * <p>
	 * Q12, decided: {@code reviewedLanguages} records the draft's languages a native speaker has
	 * reviewed, on the version; a module counts for certification only when its current version has
	 * every language of the market reviewed, so a module a certification path requires is published
	 * only with all of them.
	 * @param reviewedLanguages the draft's languages a native speaker reviewed for this version
	 * @throws TrainingStateConflictException for a RETIRED module
	 * @throws TrainingInvalidInputException if the draft is not complete, a reviewed language is not
	 * one of the draft's ({@code language_not_offered}), or a module a path requires lacks a review
	 * of one of the market's certification languages ({@code language_review_required})
	 */
	@Transactional
	public TrainingModuleView publish(UUID moduleId, long lockVersion, @Nullable String note,
			List<String> reviewedLanguages, Actor actor) {
		TrainingModuleEntity module = lockForChange(moduleId, lockVersion);
		if (TrainingModuleLifecycle.TABLE.find(module.getStatus(), Event.PUBLISH).isEmpty()) {
			throw new TrainingStateConflictException("A " + module.getStatus() + " module is not published");
		}
		TrainingModuleContent draft = ContentCodec.read(module.getDraftContent());
		// Content files arrive with P1.T1c: until then a module has none, usable or available.
		Set<String> marketLanguages = marketLanguages();
		List<InputError> errors = new ArrayList<>(DraftChecks.checkPublication(draft, marketLanguages,
				marketCategories(), contentFiles(moduleId), Set.of()));
		for (int i = 0; i < reviewedLanguages.size(); i++) {
			if (!draft.languages().contains(reviewedLanguages.get(i))) {
				errors.add(new InputError("/reviewedLanguages/" + i, "language_not_offered"));
			}
		}
		// Q12: a module a path requires keeps counting only with a review of each certification
		// language of the market (none configured: no module counts anyway).
		// OPEN-QUESTION (Q12, https://github.com/zekariass/home-service/pull/94): the reviewer is the
		// publisher's own statement; no reviewer identity is recorded. Placeholder: the publishing staff
		// member records which languages a native speaker reviewed.
		Set<String> certification = this.paths.certificationLanguages().orElse(Set.of());
		if (!this.paths.requiredBy(moduleId).isEmpty() && !reviewedLanguages.containsAll(certification)) {
			errors.add(new InputError("/reviewedLanguages", "language_review_required"));
		}
		TrainingInvalidInputException.throwIfAny("The draft is not complete.", errors);
		this.transitions.changeModule(module, Event.PUBLISH, actor,
				new TrainingModuleLifecycle.Context(errors.isEmpty(), true));
		int number = (module.getCurrentVersion() == null) ? 1 : module.getCurrentVersion() + 1;
		@Nullable Integer passMark = (draft.quiz() == null) ? null
				: (draft.passMarkPercent() != null) ? draft.passMarkPercent()
						: this.records.settings().getQuizPassMarkPercent();
		this.versions.save(new TrainingModuleVersionEntity(moduleId, number, module.getDraftContent(), passMark,
				this.records.now(), TrainingActorView.staffId(actor), note, reviewedLanguages));
		module.published(number, this.records.now());
		this.records.audit(actor, PUBLISHED_ACTION, TrainingModuleLifecycle.RECORD_TYPE, moduleId,
				Map.of("code", module.getCode(), "version", number, "reviewedLanguages",
						reviewedLanguages.stream().sorted().distinct().toList()));
		this.modules.flush();
		return view(module, this.versions.findByModuleIdOrderByVersionNumberDesc(moduleId));
	}

	/**
	 * Retires the module, which is final: no new attempt or download is issued, open attempts can
	 * still be submitted until they expire, and completions and awards stand (Q14, decided: a
	 * module a path requires is never retired, so retiring leaves every award valid).
	 * @throws TrainingStateConflictException for a module already RETIRED, or one a certification
	 * path level requires ({@code requiredBy})
	 */
	@Transactional
	public TrainingModuleView retire(UUID moduleId, long lockVersion, String reason, Actor actor) {
		TrainingModuleEntity module = lockForChange(moduleId, lockVersion);
		this.transitions.changeModule(module, Event.RETIRE, actor,
				new TrainingModuleLifecycle.Context(true, this.paths.requiredBy(moduleId).isEmpty()));
		module.retired(this.records.now(), TrainingActorView.staffId(actor), reason);
		// The reason stays on the record: never free text in the AuditLog.
		this.records.audit(actor, RETIRED_ACTION, TrainingModuleLifecycle.RECORD_TYPE, moduleId,
				Map.of("code", module.getCode()));
		this.modules.flush();
		return view(module, this.versions.findByModuleIdOrderByVersionNumberDesc(moduleId));
	}

	/**
	 * A published version exactly as published, with its answer keys.
	 * @throws TrainingModuleVersionNotFoundException for a version never published
	 */
	@Transactional(readOnly = true)
	public TrainingModuleVersionView version(UUID moduleId, int version) {
		TrainingModuleEntity module = find(moduleId);
		return this.versions.findByModuleIdAndVersionNumber(moduleId, version)
			.map(found -> TrainingViews.version(module, found))
			.orElseThrow(() -> new TrainingModuleVersionNotFoundException(moduleId, version));
	}

	private TrainingModuleView view(TrainingModuleEntity module, List<TrainingModuleVersionEntity> versionsNewestFirst) {
		return TrainingViews.module(module, versionsNewestFirst, this.paths.requiredBy(module.id()));
	}

	private TrainingModuleEntity find(UUID moduleId) {
		return this.modules.findById(moduleId).orElseThrow(() -> new TrainingModuleNotFoundException(moduleId));
	}

	private TrainingModuleEntity lockForChange(UUID moduleId, long lockVersion) {
		TrainingModuleEntity module = this.modules.findForUpdate(moduleId)
			.orElseThrow(() -> new TrainingModuleNotFoundException(moduleId));
		if (module.getVersion() != lockVersion) {
			throw new ObjectOptimisticLockingFailureException(TrainingModuleEntity.class, moduleId);
		}
		return module;
	}

	private Optional<TrainingModuleVersionEntity> currentVersion(TrainingModuleEntity module) {
		Integer current = module.getCurrentVersion();
		return (current == null) ? Optional.empty()
				: this.versions.findByModuleIdAndVersionNumber(module.id(), current);
	}

	private Map<UUID, TrainingModuleVersionEntity> currentVersions(List<TrainingModuleEntity> modules) {
		if (modules.isEmpty()) {
			return Map.of();
		}
		return this.versions.findCurrentVersions(modules.stream().map(TrainingModuleEntity::id).toList())
			.stream()
			.collect(Collectors.toMap(TrainingModuleVersionEntity::getModuleId, Function.identity()));
	}

	private static TrainingModuleContent listedContent(TrainingModuleEntity module,
			@Nullable TrainingModuleVersionEntity current) {
		return ContentCodec.read((current == null) ? module.getDraftContent() : current.getContent());
	}

	/**
	 * The module's content files that are not REJECTED. Content files arrive with P0.16's training
	 * file purpose (P1.T1c, Follow-ups): until then a module has none, so every file reference in a
	 * draft is {@code unknown_file}.
	 */
	private static Set<UUID> contentFiles(UUID moduleId) {
		return Set.of();
	}

	private Set<String> marketLanguages() {
		return this.markets.currentMarket()
			.languages()
			.stream()
			.map(LanguageView::code)
			.collect(Collectors.toSet());
	}

	private Set<String> marketCategories() {
		return this.catalogue.findActiveCategories().stream().map(CategoryView::code).collect(Collectors.toSet());
	}

	static String encodeCursor(String code) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(code.getBytes(StandardCharsets.UTF_8));
	}

	static @Nullable String decodeCursor(@Nullable String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return null;
		}
		try {
			String code = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
			if (!code.matches("[a-z][a-z0-9]*(-[a-z0-9]+)*")) {
				throw new TrainingInvalidCursorException();
			}
			return code;
		}
		catch (IllegalArgumentException ex) {
			throw new TrainingInvalidCursorException();
		}
	}

}
