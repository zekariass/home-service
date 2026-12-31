package com.homeservice.api.promotions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.promotions.PromotionInvalidInputException.InputError;
import com.homeservice.api.promotions.persistence.InvoiceDiscountEntity;
import com.homeservice.api.promotions.persistence.InvoiceDiscountRepository;
import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.PromotionEntity;
import com.homeservice.api.promotions.persistence.PromotionRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.reference.ReferenceCodeFormat;
import com.homeservice.api.shared.reference.ReferenceCodeGenerator;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.Timers;

/**
 * Promotions in Admin (promotions.yaml {@code /api/v1/admin/promotions}): staff create and edit
 * DRAFTs, submit them, and a checker who is none of their makers approves or rejects them
 * (MAKER-CHECKER, Q18); pausing and ending take effect at once. Every change locks the promotion's
 * row, reads it again and compares the {@code lockVersion} the client read (409
 * {@code concurrent-change} otherwise), and writes the status history and the AuditLog last, in
 * the same transaction (LOCK ORDER step 7). Works in the caller's market.
 * <p>
 * OPEN-QUESTION (P1.Q0-C, Q18; https://github.com/zekariass/home-service/pull/98): the contract
 * mirrors a submission into identity's approval queue as an owner-decided request; identity has no
 * owner-decided request on main (pricing's Q4 prerequisite), so the maker-checker rule is enforced
 * here alone and the mirror is a follow-up.
 */
@Service
public class PromotionAdminService {

	static final ReferenceCodeFormat REFERENCE_FORMAT = ReferenceCodeFormat.withPrefix("PR");

	static final String CREATE_OPERATION = "createAdminPromotion";

	static final String TARGET_TYPE = "promotions.promotion";

	private final PromotionRepository promotions;

	private final InvoiceDiscountRepository discounts;

	private final PromotionCounters counters;

	private final PromotionRecords records;

	private final PromotionIdempotency idempotency;

	private final CatalogueService catalogue;

	private final ReferenceCodeGenerator references;

	private final Timers timers;

	private final EntityManager entityManager;

	PromotionAdminService(PromotionRepository promotions, InvoiceDiscountRepository discounts,
			PromotionCounters counters, PromotionRecords records, PromotionIdempotency idempotency,
			CatalogueService catalogue, ReferenceCodeGenerator references, Timers timers, EntityManager entityManager) {
		this.promotions = promotions;
		this.discounts = discounts;
		this.counters = counters;
		this.records = records;
		this.idempotency = idempotency;
		this.catalogue = catalogue;
		this.references = references;
		this.timers = timers;
		this.entityManager = entityManager;
	}

	// --- Reading ---

	/** A page of the market's promotions, newest first. */
	@Transactional(readOnly = true)
	public PromotionPage list(@Nullable PromotionStatus status, @Nullable PromotionKind kind, @Nullable String cursor,
			int limit) {
		MarketScope.require();
		List<PromotionEntity> page = this.promotions.findPage(status, kind, PromotionCursor.decode(cursor),
				PageRequest.of(0, limit + 1));
		boolean more = page.size() > limit;
		List<PromotionEntity> items = more ? page.subList(0, limit) : page;
		Map<UUID, PromotionCounters.Usage> usage = this.counters.usageOf(items.stream().map(PromotionEntity::id).toList());
		return new PromotionPage(items.stream().map(promotion -> PromotionViews.promotion(promotion, usage.get(promotion.id())))
			.toList(), more ? PromotionCursor.encode(items.getLast().id()) : null);
	}

	/** @throws PromotionNotFoundException if the market has no such promotion */
	@Transactional(readOnly = true)
	public PromotionView get(UUID promotionId) {
		MarketScope.require();
		return view(find(promotionId));
	}

	/** A page of a promotion's discounts, newest first. */
	@Transactional(readOnly = true)
	public InvoiceDiscountPage redemptions(UUID promotionId, @Nullable String cursor, int limit) {
		MarketScope.require();
		PromotionEntity promotion = find(promotionId);
		List<InvoiceDiscountEntity> page = this.discounts.findPageByPromotion(promotionId, PromotionCursor.decode(cursor),
				PageRequest.of(0, limit + 1));
		boolean more = page.size() > limit;
		List<InvoiceDiscountEntity> items = more ? page.subList(0, limit) : page;
		Map<UUID, PromotionEntity> byId = Map.of(promotion.id(), promotion);
		return new InvoiceDiscountPage(items.stream().map(discount -> PromotionViews.discount(discount, byId)).toList(),
				more ? PromotionCursor.encode(items.getLast().id()) : null);
	}

	/** Every discount ever held on the invoice, released ones included, oldest first. */
	@Transactional(readOnly = true)
	public List<InvoiceDiscountView> invoiceDiscounts(UUID invoiceId) {
		MarketScope.require();
		List<InvoiceDiscountEntity> all = this.discounts.findByInvoiceIdOrderByIdAsc(invoiceId);
		Map<UUID, PromotionEntity> byId = new LinkedHashMap<>();
		this.promotions
			.findAllById(all.stream().map(InvoiceDiscountEntity::getPromotionId).filter(Objects::nonNull)
				.map(Objects::requireNonNull).distinct().toList())
			.forEach(promotion -> byId.put(promotion.id(), promotion));
		Map<UUID, List<PromotionCounters.GrantShare>> reserved = this.counters.grantsOf(all.stream()
			.filter(discount -> discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT)
			.map(InvoiceDiscountEntity::id)
			.toList());
		return all.stream()
			.map(discount -> PromotionViews.discount(discount, byId, reserved.getOrDefault(discount.id(), List.of())
				.stream()
				.map(PromotionCounters.GrantShare::grantId)
				.toList()))
			.toList();
	}

	/** The ID of the promotion with this code, if there is one (matched in upper case). */
	@Transactional(readOnly = true)
	public Optional<UUID> findIdByCode(String code) {
		MarketScope.require();
		return this.promotions.findByCode(code.toUpperCase(java.util.Locale.ROOT)).map(PromotionEntity::id);
	}

	// --- Creating and editing a draft ---

	/**
	 * Creates a DRAFT promotion, or answers as the first request with this Idempotency-Key did.
	 * @param request the request's canonical form (method, path and body), which the key's
	 * fingerprint covers
	 * @throws PromotionInvalidInputException with one code per problem
	 * @throws PromotionIdempotencyKeyReusedException if the key was used with another request
	 */
	@Transactional(noRollbackFor = { PromotionInvalidInputException.class, PromotionRefusalReplayException.class })
	public PromotionView create(PromotionKind kind, PromotionTerms terms, Actor actor, String idempotencyKey,
			String request) {
		MarketScope.require();
		UUID staffId = staffId(actor);
		Instant now = this.records.now();
		PromotionIdempotency.Request keyed = new PromotionIdempotency.Request(CREATE_OPERATION, "staff:" + staffId,
				idempotencyKey, request);
		this.idempotency.lock(keyed);
		Optional<PromotionIdempotency.Answer> answer = this.idempotency.find(keyed, now);
		if (answer.isPresent()) {
			PromotionRefusalReplayException refusal = answer.get().refusal();
			if (refusal != null) {
				throw refusal;
			}
			return view(find(Objects.requireNonNull(answer.get().resultId())));
		}
		try {
			String currency = this.records.market().defaultCurrency().code();
			validate(kind, terms, currency, null);
			PromotionEntity promotion = new PromotionEntity(nextReference(), kind, currency, staffId,
					PromotionCodec.ids(List.of(staffId)));
			apply(promotion, terms);
			this.promotions.saveAndFlush(promotion);
			this.records.recordCreated(PromotionLifecycle.RECORD_TYPE, promotion.id(), PromotionStatus.DRAFT,
					PromotionLifecycle.CREATED_EVENT, actor, PromotionRecords.STAFF_SOURCE);
			audit(actor, "promotions.promotion.created", promotion);
			this.idempotency.succeeded(keyed, promotion.id(), now);
			return view(promotion);
		}
		catch (PromotionInvalidInputException refusal) {
			this.idempotency.refused(keyed, refusal, now);
			throw refusal;
		}
	}

	/**
	 * Replaces the terms of a DRAFT; the editor becomes one of its makers.
	 * @throws PromotionStateConflictException if it is not a DRAFT
	 */
	@Transactional
	public PromotionView update(UUID promotionId, long lockVersion, PromotionTerms terms, Actor actor) {
		PromotionEntity promotion = lockForChange(promotionId, lockVersion);
		if (promotion.getStatus() != PromotionStatus.DRAFT) {
			throw new PromotionStateConflictException("promotion " + promotionId + " is " + promotion.getStatus());
		}
		validate(promotion.getKind(), terms, promotion.getCurrency(), promotion.id());
		apply(promotion, terms);
		addMaker(promotion, staffId(actor));
		flush();
		audit(actor, "promotions.promotion.updated", promotion);
		return view(promotion);
	}

	// --- The lifecycle ---

	/** DRAFT -submit-> PENDING_APPROVAL; the submitter becomes one of its makers. */
	@Transactional
	public PromotionView submit(UUID promotionId, long lockVersion, @Nullable String note, Actor actor) {
		PromotionEntity promotion = lockForChange(promotionId, lockVersion);
		requireStatus(promotion, PromotionStatus.DRAFT);
		Instant now = this.records.now();
		PromotionInvalidInputException.throwIfAny(incomplete(promotion));
		requireNotPassed(promotion, now);
		requireNoOtherActiveReferral(promotion);
		promotion.recordSubmission(now);
		addMaker(promotion, staffId(actor));
		changeStatus(promotion, PromotionLifecycle.Event.SUBMIT, actor, PromotionLifecycle.Context.READY, note);
		return view(promotion);
	}

	/** PENDING_APPROVAL -withdraw-> DRAFT. */
	@Transactional
	public PromotionView withdraw(UUID promotionId, long lockVersion, @Nullable String note, Actor actor) {
		PromotionEntity promotion = lockForChange(promotionId, lockVersion);
		requireStatus(promotion, PromotionStatus.PENDING_APPROVAL);
		changeStatus(promotion, PromotionLifecycle.Event.WITHDRAW, actor, PromotionLifecycle.Context.READY, note);
		return view(promotion);
	}

	/**
	 * The checker's decision: APPROVE (PENDING_APPROVAL -approve-> ACTIVE, with the expiry timer at
	 * {@code validUntil}) or REJECT (-reject-> DRAFT, with a note).
	 * @throws PromotionMakerCannotApproveException if the checker is one of its makers
	 */
	@Transactional
	public PromotionView decide(UUID promotionId, long lockVersion, boolean approve, @Nullable String note,
			Actor actor) {
		if (!approve && note == null) {
			throw new PromotionInvalidInputException("/note", PromotionInvalidInputException.REQUIRED);
		}
		PromotionEntity promotion = lockForChange(promotionId, lockVersion);
		requireStatus(promotion, PromotionStatus.PENDING_APPROVAL);
		UUID checker = staffId(actor);
		if (PromotionCodec.ids(promotion.getMakerIds()).contains(checker)) {
			throw new PromotionMakerCannotApproveException();
		}
		Instant now = this.records.now();
		if (!approve) {
			changeStatus(promotion, PromotionLifecycle.Event.REJECT, actor, PromotionLifecycle.Context.READY, note);
			return view(promotion);
		}
		requireNotPassed(promotion, now);
		requireNoOtherActiveReferral(promotion);
		promotion.recordApproval(checker, now);
		Instant until = promotion.getValidUntil();
		if (until != null) {
			this.timers.schedule(PromotionExpiry.timer(promotion.id(), until));
		}
		changeStatus(promotion, PromotionLifecycle.Event.APPROVE, actor, PromotionLifecycle.Context.READY, note);
		return view(promotion);
	}

	/** ACTIVE -pause-> PAUSED, at once. */
	@Transactional
	public PromotionView pause(UUID promotionId, long lockVersion, @Nullable String note, Actor actor) {
		PromotionEntity promotion = lockForChange(promotionId, lockVersion);
		requireStatus(promotion, PromotionStatus.ACTIVE);
		changeStatus(promotion, PromotionLifecycle.Event.PAUSE, actor, PromotionLifecycle.Context.READY, note);
		return view(promotion);
	}

	/** PAUSED -resume-> ACTIVE, with the approved terms unchanged. */
	@Transactional
	public PromotionView resume(UUID promotionId, long lockVersion, @Nullable String note, Actor actor) {
		PromotionEntity promotion = lockForChange(promotionId, lockVersion);
		requireStatus(promotion, PromotionStatus.PAUSED);
		requireNotPassed(promotion, this.records.now());
		requireNoOtherActiveReferral(promotion);
		changeStatus(promotion, PromotionLifecycle.Event.RESUME, actor, PromotionLifecycle.Context.READY, note);
		return view(promotion);
	}

	/** DRAFT, ACTIVE or PAUSED -end-> ENDED, final, at once. */
	@Transactional
	public PromotionView end(UUID promotionId, long lockVersion, @Nullable String note, Actor actor) {
		PromotionEntity promotion = lockForChange(promotionId, lockVersion);
		promotion.recordEnd(this.records.now());
		changeStatus(promotion, PromotionLifecycle.Event.END, actor, PromotionLifecycle.Context.READY, note);
		return view(promotion);
	}

	/**
	 * The expiry timer's work: ACTIVE or PAUSED -expire-> ENDED once {@code validUntil} has passed.
	 * Called in the timer's transaction, with the promotion's row locked.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	void expire(PromotionEntity promotion) {
		Instant now = this.records.now();
		Instant until = promotion.getValidUntil();
		if (until == null || now.isBefore(until)
				|| (promotion.getStatus() != PromotionStatus.ACTIVE && promotion.getStatus() != PromotionStatus.PAUSED)) {
			return;
		}
		promotion.recordEnd(now);
		changeStatus(promotion, PromotionLifecycle.Event.EXPIRE, PromotionRecords.system(),
				new PromotionLifecycle.Context(true, true, false, true), null);
	}

	/**
	 * Every status change of a promotion: the table's row (a rejection is a 409), the new status,
	 * then, last (step 7), the history with the event's name (never the note), the AuditLog and the
	 * event. The caller has locked the promotion's row and stored the change's own facts.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<PromotionStatus, PromotionLifecycle.Event> changeStatus(PromotionEntity promotion,
			PromotionLifecycle.Event event, Actor actor, PromotionLifecycle.Context context, @Nullable String note) {
		TransitionResult<PromotionStatus, PromotionLifecycle.Event> result = PromotionRecords
			.apply(PromotionLifecycle.TABLE, promotion.getStatus(), event, actor, context);
		boolean expiry = event == PromotionLifecycle.Event.EXPIRE;
		promotion.changeStatus(result.to());
		if (!expiry) {
			promotion.noteByStaff(note);
		}
		flush();
		this.records.recordTransition(PromotionLifecycle.RECORD_TYPE, promotion.id(), result,
				expiry ? PromotionRecords.SYSTEM_SOURCE : PromotionRecords.STAFF_SOURCE, expiry ? "VALIDITY_ENDED" : null);
		audit(actor, auditAction(event), promotion);
		this.records.publish(new PromotionStatusChanged(UuidV7.next(), MarketScope.require(), promotion.id(),
				result.from(), result.to()));
		return result;
	}

	private static String auditAction(PromotionLifecycle.Event event) {
		return switch (event) {
			case SUBMIT -> "promotions.promotion.submitted";
			case WITHDRAW -> "promotions.promotion.withdrawn";
			case APPROVE -> "promotions.promotion.approved";
			case REJECT -> "promotions.promotion.rejected";
			case PAUSE -> "promotions.promotion.paused";
			case RESUME -> "promotions.promotion.resumed";
			case END, EXPIRE -> "promotions.promotion.ended";
		};
	}

	// --- Helpers ---

	/**
	 * Writes the changes now, so the unique indexes (one code per market, one ACTIVE referral
	 * programme) answer before the history is written: a violation is a 409 (or the code's 422).
	 */
	private void flush() {
		try {
			this.promotions.flush();
		}
		catch (DataIntegrityViolationException violation) {
			String message = String.valueOf(violation.getMostSpecificCause().getMessage());
			if (message.contains("promotions_market_code")) {
				throw new PromotionInvalidInputException("/code", PromotionInvalidInputException.CODE_TAKEN);
			}
			if (message.contains("promotions_one_active_referral")) {
				throw new PromotionStateConflictException("another REFERRAL promotion is ACTIVE");
			}
			throw violation;
		}
	}

	private void audit(Actor actor, String action, PromotionEntity promotion) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("promotionId", promotion.id().toString());
		details.put("kind", promotion.getKind().name());
		details.put("status", promotion.getStatus().name());
		details.put("lockVersion", promotion.getVersion());
		details.put("termsHash", PromotionCodec.termsHash(promotion));
		this.records.audit(actor, action, TARGET_TYPE, promotion.id(), details);
	}

	private PromotionView view(PromotionEntity promotion) {
		return PromotionViews.promotion(promotion, this.counters.usageOf(List.of(promotion.id())).get(promotion.id()));
	}

	private PromotionEntity find(UUID promotionId) {
		return this.promotions.findById(promotionId).orElseThrow(() -> new PromotionNotFoundException(promotionId));
	}

	/** Locks the promotion's row, reads it again, and compares the client's lockVersion. */
	private PromotionEntity lockForChange(UUID promotionId, long lockVersion) {
		MarketScope.require();
		PromotionEntity promotion = this.promotions.findForUpdate(promotionId)
			.orElseThrow(() -> new PromotionNotFoundException(promotionId));
		this.entityManager.refresh(promotion);
		if (promotion.getVersion() != lockVersion) {
			throw new ObjectOptimisticLockingFailureException(PromotionEntity.class, promotionId);
		}
		return promotion;
	}

	private static void requireStatus(PromotionEntity promotion, PromotionStatus status) {
		if (promotion.getStatus() != status) {
			throw new PromotionStateConflictException(
					"promotion " + promotion.id() + " is " + promotion.getStatus() + ", not " + status);
		}
	}

	private static void requireNotPassed(PromotionEntity promotion, Instant now) {
		Instant until = promotion.getValidUntil();
		if (until != null && !now.isBefore(until)) {
			throw new PromotionInvalidInputException("/validUntil", PromotionInvalidInputException.VALIDITY_PASSED);
		}
	}

	private void requireNoOtherActiveReferral(PromotionEntity promotion) {
		if (promotion.getKind() == PromotionKind.REFERRAL && this.promotions
			.existsByKindAndStatusAndIdNot(PromotionKind.REFERRAL, PromotionStatus.ACTIVE, promotion.id())) {
			throw new PromotionStateConflictException("another REFERRAL promotion is ACTIVE");
		}
	}

	private static void addMaker(PromotionEntity promotion, UUID staffId) {
		Set<UUID> makers = new LinkedHashSet<>(PromotionCodec.ids(promotion.getMakerIds()));
		makers.add(staffId);
		promotion.recordMakers(PromotionCodec.ids(List.copyOf(makers)));
	}

	private static UUID staffId(Actor actor) {
		if (actor.type() != ActorType.STAFF) {
			throw new IllegalArgumentException("Only staff manage promotions");
		}
		return UUID.fromString(actor.id());
	}

	private String nextReference() {
		return this.references.next(REFERENCE_FORMAT, code -> this.promotions.existsByReference(code.value())).value();
	}

	private void apply(PromotionEntity promotion, PromotionTerms terms) {
		CurrencyDefinition currency = this.records.currency(promotion.getCurrency());
		PromotionTerms.Discount discount = terms.discount();
		PromotionTerms.Eligibility eligibility = terms.eligibility();
		PromotionTerms.Referral referral = terms.referral();
		String code = terms.code();
		promotion.replaceTerms(currency, PromotionCodec.names(terms.names()),
				(code == null) ? null : code.toUpperCase(java.util.Locale.ROOT),
				(discount == null) ? null : discount.type(),
				(discount == null || discount.percent() == null) ? null : discount.percent(),
				(discount == null) ? null : discount.maximumDiscount(), (discount == null) ? null : discount.amount(),
				(eligibility == null) ? null : eligibility.firstBookingOnly(),
				(eligibility == null) ? null : PromotionCodec.strings(eligibility.serviceCodes()),
				(eligibility == null) ? null : PromotionCodec.items(eligibility.items()),
				(eligibility == null) ? null : eligibility.minimumSpend(), terms.usageLimit(), terms.usageLimitPerCustomer(),
				(referral == null) ? null : referral.referrerReward(), (referral == null) ? null : referral.referredReward(),
				(referral == null) ? null : referral.rewardExpiryDays(), (referral == null) ? null : referral.claimWindowDays(),
				(referral == null) ? null : referral.maxClaimsPerReferrer(), terms.validFrom(), terms.validUntil());
	}

	// --- Validation (promotions.yaml createAdminPromotion's 422 codes) ---

	private void validate(PromotionKind kind, PromotionTerms terms, String currency, @Nullable UUID self) {
		List<InputError> errors = new ArrayList<>();
		CurrencyDefinition definition = this.records.currency(currency);
		Set<String> languages = this.records.market().languages().stream().map(LanguageView::code)
			.collect(Collectors.toSet());
		Set<String> seen = new HashSet<>();
		if (terms.names().isEmpty()) {
			errors.add(new InputError("/names", PromotionInvalidInputException.INVALID));
		}
		for (int i = 0; i < terms.names().size(); i++) {
			PromotionName name = terms.names().get(i);
			if (!languages.contains(name.language()) || !seen.add(name.language())) {
				errors.add(new InputError("/names/" + i + "/language", PromotionInvalidInputException.INVALID));
			}
			if (name.name().isBlank()) {
				errors.add(new InputError("/names/" + i + "/name", PromotionInvalidInputException.INVALID));
			}
		}
		if (kind == PromotionKind.CODE) {
			requirePresent(errors, "/code", terms.code());
			requirePresent(errors, "/discount", terms.discount());
			requirePresent(errors, "/eligibility", terms.eligibility());
			requirePresent(errors, "/usageLimit", terms.usageLimit());
			requirePresent(errors, "/usageLimitPerCustomer", terms.usageLimitPerCustomer());
			requirePresent(errors, "/validUntil", terms.validUntil());
			requireAbsent(errors, "/referral", terms.referral());
			validateDiscount(errors, terms.discount(), definition);
			validateEligibility(errors, terms.eligibility(), definition);
			String code = terms.code();
			if (code != null) {
				this.promotions.findByCode(code.toUpperCase(java.util.Locale.ROOT))
					.filter(found -> !found.id().equals(self))
					.ifPresent(found -> errors.add(new InputError("/code", PromotionInvalidInputException.CODE_TAKEN)));
			}
		}
		else {
			requirePresent(errors, "/referral", terms.referral());
			requireAbsent(errors, "/code", terms.code());
			requireAbsent(errors, "/discount", terms.discount());
			requireAbsent(errors, "/eligibility", terms.eligibility());
			requireAbsent(errors, "/usageLimit", terms.usageLimit());
			requireAbsent(errors, "/usageLimitPerCustomer", terms.usageLimitPerCustomer());
			PromotionTerms.Referral referral = terms.referral();
			if (referral != null) {
				validateMoney(errors, "/referral/referrerReward", referral.referrerReward(), definition);
				validateMoney(errors, "/referral/referredReward", referral.referredReward(), definition);
			}
		}
		Instant from = terms.validFrom();
		Instant until = terms.validUntil();
		if (from != null && until != null && !until.isAfter(from)) {
			errors.add(new InputError("/validUntil", PromotionInvalidInputException.VALIDITY_ORDER));
		}
		PromotionInvalidInputException.throwIfAny(errors);
	}

	private static void validateDiscount(List<InputError> errors, PromotionTerms.@Nullable Discount discount,
			CurrencyDefinition definition) {
		if (discount == null) {
			return;
		}
		if (discount.type() == DiscountType.PERCENTAGE) {
			BigDecimal percent = discount.percent();
			if (percent == null) {
				errors.add(new InputError("/discount/percent", PromotionInvalidInputException.REQUIRED));
			}
			else if (percent.signum() <= 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0 || percent.scale() > 4) {
				errors.add(new InputError("/discount/percent", PromotionInvalidInputException.INVALID));
			}
			requireAbsent(errors, "/discount/amount", discount.amount());
			Money maximum = discount.maximumDiscount();
			if (maximum != null) {
				validateMoney(errors, "/discount/maximumDiscount", maximum, definition);
			}
		}
		else {
			requireAbsent(errors, "/discount/percent", discount.percent());
			requireAbsent(errors, "/discount/maximumDiscount", discount.maximumDiscount());
			Money amount = discount.amount();
			if (amount == null) {
				errors.add(new InputError("/discount/amount", PromotionInvalidInputException.REQUIRED));
			}
			else {
				validateMoney(errors, "/discount/amount", amount, definition);
			}
		}
	}

	private void validateEligibility(List<InputError> errors, PromotionTerms.@Nullable Eligibility eligibility,
			CurrencyDefinition definition) {
		if (eligibility == null) {
			return;
		}
		List<String> serviceCodes = eligibility.serviceCodes();
		if (new HashSet<>(serviceCodes).size() != serviceCodes.size()) {
			errors.add(new InputError("/eligibility/serviceCodes", PromotionInvalidInputException.INVALID));
		}
		for (int i = 0; i < serviceCodes.size(); i++) {
			try {
				this.catalogue.getActiveService(serviceCodes.get(i));
			}
			catch (ServiceNotFoundException unknown) {
				errors.add(new InputError("/eligibility/serviceCodes/" + i, PromotionInvalidInputException.UNKNOWN_SERVICE));
			}
		}
		if (eligibility.items().isEmpty() || new HashSet<>(eligibility.items()).size() != eligibility.items().size()) {
			errors.add(new InputError("/eligibility/items", PromotionInvalidInputException.INVALID));
		}
		Money minimum = eligibility.minimumSpend();
		if (minimum != null) {
			validateMoney(errors, "/eligibility/minimumSpend", minimum, definition);
		}
	}

	private static void validateMoney(List<InputError> errors, String pointer, Money money,
			CurrencyDefinition definition) {
		if (!money.currency().equals(definition.code())) {
			errors.add(new InputError(pointer + "/currency", PromotionInvalidInputException.CURRENCY_MISMATCH));
		}
		else if (!money.isPositive() || !money.isAlignedTo(definition)) {
			errors.add(new InputError(pointer + "/amount", PromotionInvalidInputException.INVALID));
		}
	}

	private static void requirePresent(List<InputError> errors, String pointer, @Nullable Object value) {
		if (value == null) {
			errors.add(new InputError(pointer, PromotionInvalidInputException.REQUIRED));
		}
	}

	private static void requireAbsent(List<InputError> errors, String pointer, @Nullable Object value) {
		if (value != null) {
			errors.add(new InputError(pointer, PromotionInvalidInputException.NOT_ALLOWED));
		}
	}

	/** The terms a submission still lacks, one pointer each ({@code incomplete}). */
	private static List<InputError> incomplete(PromotionEntity promotion) {
		List<InputError> missing = new ArrayList<>();
		if (promotion.getKind() == PromotionKind.CODE) {
			Map<String, @Nullable Object> required = new LinkedHashMap<>();
			required.put("/code", promotion.getCode());
			required.put("/discount", promotion.getDiscountType());
			required.put("/eligibility", promotion.getEligibilityFirstBooking());
			required.put("/usageLimit", promotion.getUsageLimit());
			required.put("/usageLimitPerCustomer", promotion.getUsageLimitPerCustomer());
			required.put("/validUntil", promotion.getValidUntil());
			required.forEach((pointer, value) -> {
				if (value == null) {
					missing.add(new InputError(pointer, PromotionInvalidInputException.INCOMPLETE));
				}
			});
		}
		else if (promotion.getReferrerReward() == null) {
			missing.add(new InputError("/referral", PromotionInvalidInputException.INCOMPLETE));
		}
		return missing;
	}

}
