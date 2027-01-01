package com.homeservice.api.promotions;

import static com.homeservice.api.billing.BillingFixtures.ETHIOPIA;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.promotions.PromotionsFixtures.CHECKER;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.billing.CheckoutDiscountSource.HeldDiscounts;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.promotions.persistence.InvoiceDiscountEntity;
import com.homeservice.api.promotions.persistence.InvoiceDiscountRepository;
import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.PromotionEntity;
import com.homeservice.api.promotions.persistence.PromotionRepository;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The promotions module's three transition tables, every row, guard, disallowed actor and missing
 * (state, event) pair, run against the database through the code every service changes a status
 * with: {@link PromotionAdminService#changeStatus} for a promotion,
 * {@link PromotionDiscountSource#commitOne} and {@link DiscountReleases#releaseOne} for an invoice
 * discount, and {@link ServiceCreditGrants#changeStatus} (a use-up through a real commit) for a
 * service credit grant. The result is read back from the stored status and its history, and the
 * side effects from what they did: the credit note issued, the use given back, the expiry timer
 * scheduled and the credit hold released.
 */
@IntegrationTest
class PromotionTransitionTablesIntegrationTest {

	static final Instant NOW = Instant.parse("2029-05-02T07:00:00Z");

	static final TransitionTableTestFactory.Fixtures<PromotionStatus, PromotionLifecycle.Event, PromotionLifecycle.Context> PROMOTION_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public PromotionLifecycle.Context passingContext(
				Transition<PromotionStatus, PromotionLifecycle.Event, PromotionLifecycle.Context> row) {
			return (row.event() == PromotionLifecycle.Event.EXPIRE) ? new PromotionLifecycle.Context(true, true, false, true)
					: PromotionLifecycle.Context.READY;
		}

		@Override
		public Optional<PromotionLifecycle.Context> failingContext(
				Transition<PromotionStatus, PromotionLifecycle.Event, PromotionLifecycle.Context> row) {
			return switch (row.event()) {
				case SUBMIT -> Optional.of(new PromotionLifecycle.Context(false, true, true, true));
				case APPROVE, REJECT -> Optional.of(new PromotionLifecycle.Context(true, false, true, true));
				case RESUME -> Optional.of(new PromotionLifecycle.Context(true, true, false, true));
				case EXPIRE -> Optional.of(PromotionLifecycle.Context.READY);
				default -> Optional.empty();
			};
		}

		@Override
		public PromotionLifecycle.Context anyContext(PromotionStatus state, PromotionLifecycle.Event event) {
			return PromotionLifecycle.Context.READY;
		}

	};

	static final TransitionTableTestFactory.Fixtures<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event, InvoiceDiscountLifecycle.Context> DISCOUNT_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public InvoiceDiscountLifecycle.Context passingContext(
				Transition<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event, InvoiceDiscountLifecycle.Context> row) {
			return new InvoiceDiscountLifecycle.Context(true);
		}

		@Override
		public Optional<InvoiceDiscountLifecycle.Context> failingContext(
				Transition<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event, InvoiceDiscountLifecycle.Context> row) {
			return Optional.of(new InvoiceDiscountLifecycle.Context(false));
		}

		@Override
		public InvoiceDiscountLifecycle.Context anyContext(InvoiceDiscountStatus state,
				InvoiceDiscountLifecycle.Event event) {
			return new InvoiceDiscountLifecycle.Context(true);
		}

	};

	static final TransitionTableTestFactory.Fixtures<ServiceCreditGrantStatus, ServiceCreditGrantLifecycle.Event, ServiceCreditGrantLifecycle.Context> GRANT_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public ServiceCreditGrantLifecycle.Context passingContext(
				Transition<ServiceCreditGrantStatus, ServiceCreditGrantLifecycle.Event, ServiceCreditGrantLifecycle.Context> row) {
			return switch (row.event()) {
				case EXPIRE -> new ServiceCreditGrantLifecycle.Context(true, false);
				case USE_UP -> new ServiceCreditGrantLifecycle.Context(false, true);
				default -> new ServiceCreditGrantLifecycle.Context(false, false);
			};
		}

		@Override
		public Optional<ServiceCreditGrantLifecycle.Context> failingContext(
				Transition<ServiceCreditGrantStatus, ServiceCreditGrantLifecycle.Event, ServiceCreditGrantLifecycle.Context> row) {
			return switch (row.event()) {
				case EXPIRE -> Optional.of(new ServiceCreditGrantLifecycle.Context(false, true));
				case USE_UP -> Optional.of(new ServiceCreditGrantLifecycle.Context(true, false));
				default -> Optional.empty();
			};
		}

		@Override
		public ServiceCreditGrantLifecycle.Context anyContext(ServiceCreditGrantStatus state,
				ServiceCreditGrantLifecycle.Event event) {
			return new ServiceCreditGrantLifecycle.Context(true, true);
		}

		/**
		 * Staff decide as the checker (the grant stores the decider's ID); the system is the
		 * promotions module, as the commit that uses a grant up applies it.
		 */
		@Override
		public Actor actor(ActorType type) {
			return switch (type) {
				case STAFF -> CHECKER;
				case SYSTEM -> PromotionRecords.system();
				default -> new Actor(type, "test-" + type.name().toLowerCase(java.util.Locale.ROOT));
			};
		}

	};

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	PromotionAdminService admin;

	@Autowired
	PromotionRepository promotions;

	@Autowired
	InvoiceDiscountRepository discounts;

	@Autowired
	PromotionDiscountSource discountSource;

	@Autowired
	DiscountReleases releases;

	@Autowired
	DiscountRestores restores;

	@Autowired
	InvoiceService invoices;

	@Autowired
	StatusHistory history;

	@Autowired
	ServiceCreditGrants grants;

	@Autowired
	ServiceCreditAdminService creditAdmin;

	@Autowired
	PromotionCounters counters;

	@Autowired
	Timers timers;

	PromotionsFixtures fixtures;

	/** The code the discounts are made with, made once per table. */
	@Nullable String code;

	@Nullable UUID codeId;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new PromotionsFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@TestFactory
	Stream<DynamicNode> thePromotionTable() {
		return TransitionTableTestFactory.forTable(PromotionLifecycle.TABLE, PROMOTION_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID id = promotionIn(from);
				int entries = timeline(PromotionLifecycle.RECORD_TYPE, id).size();

				TransitionResult<PromotionStatus, PromotionLifecycle.Event> applied = unwrapRejection(
						() -> this.fixtures.inTransaction(() -> {
							PromotionEntity promotion = this.promotions.findForUpdate(id).orElseThrow();
							// As the service does: the approval's own facts are stored with the status.
							if (event == PromotionLifecycle.Event.APPROVE) {
								promotion.recordApproval(PromotionsFixtures.CHECKER_ID, NOW);
							}
							return this.admin.changeStatus(promotion, event, actor, context, null);
						}));

				StatusHistoryEntry entry = lastEntry(PromotionLifecycle.RECORD_TYPE, id, entries, from.name(), event);
				PromotionStatus to = PromotionStatus.valueOf(entry.newStatus());
				assertThat(to).isEqualTo(applied.to());
				assertThat(this.fixtures.statusOf("promotions", id)).isEqualTo(to.name());
				return new TransitionResult<>(PromotionLifecycle.TABLE.name(), from, event, to, entry.actor(), List.of());
			})
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> theInvoiceDiscountTable() {
		return TransitionTableTestFactory.forTable(InvoiceDiscountLifecycle.TABLE, DISCOUNT_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID id = discountIn(from);
				UUID promotionId = requireCodeId();
				int entries = timeline(InvoiceDiscountLifecycle.RECORD_TYPE, id).size();
				int usesBefore = this.fixtures.usesCounted(promotionId);
				boolean creditNoteBefore = inEthiopia(
						() -> this.discounts.findById(id).orElseThrow().getCreditNoteId()) != null;

				TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> applied = unwrapRejection(
						() -> this.fixtures.inTransaction(() -> change(id, event, actor, context)));

				StatusHistoryEntry entry = lastEntry(InvoiceDiscountLifecycle.RECORD_TYPE, id, entries, from.name(),
						event);
				InvoiceDiscountStatus to = InvoiceDiscountStatus.valueOf(entry.newStatus());
				assertThat(to).isEqualTo(applied.to());
				assertThat(this.fixtures.statusOf("invoice_discounts", id)).isEqualTo(to.name());
				List<SideEffect> observed = new ArrayList<>();
				if (!creditNoteBefore
						&& inEthiopia(() -> this.discounts.findById(id).orElseThrow().getCreditNoteId()) != null) {
					observed.add(InvoiceDiscountLifecycle.ISSUE_CREDIT_NOTE);
				}
				if (this.fixtures.usesCounted(promotionId) == usesBefore - 1) {
					observed.add(InvoiceDiscountLifecycle.GIVE_BACK_USE);
				}
				return new TransitionResult<>(InvoiceDiscountLifecycle.TABLE.name(), from, event, to, entry.actor(),
						observed);
			})
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> theServiceCreditGrantTable() {
		return TransitionTableTestFactory.forTable(ServiceCreditGrantLifecycle.TABLE, GRANT_FIXTURES)
			.executor((from, event, actor, context) -> {
				GrantIn grant = grantIn(from);
				int entries = timeline(ServiceCreditGrantLifecycle.RECORD_TYPE, grant.id()).size();
				boolean timerBefore = hasExpiryTimer(grant.id());

				TransitionResult<ServiceCreditGrantStatus, ServiceCreditGrantLifecycle.Event> applied;
				if (event == ServiceCreditGrantLifecycle.Event.USE_UP && from == ServiceCreditGrantStatus.ACTIVE
						&& actor.type() == ActorType.SYSTEM && context.nothingRemains()) {
					// A grant is used up only by the commit that spends what remains.
					commit(java.util.Objects.requireNonNull(grant.invoice()));
					applied = null;
				}
				else {
					applied = unwrapRejection(() -> this.fixtures.inTransaction(() -> {
						this.counters.lockCreditAccount(grant.customerId(), PromotionsFixtures.CURRENCY, this.clock.instant());
						return this.grants.changeStatus(grant.id(), event, actor, context,
								(event == ServiceCreditGrantLifecycle.Event.REVOKE) ? RevocationReason.OTHER : null, null);
					}));
				}

				StatusHistoryEntry entry = lastEntry(ServiceCreditGrantLifecycle.RECORD_TYPE, grant.id(), entries,
						from.name(), event);
				ServiceCreditGrantStatus to = ServiceCreditGrantStatus.valueOf(entry.newStatus());
				if (applied != null) {
					assertThat(to).isEqualTo(applied.to());
				}
				assertThat(this.fixtures.statusOf("service_credit_grants", grant.id())).isEqualTo(to.name());
				List<SideEffect> observed = new ArrayList<>();
				if (!timerBefore && hasExpiryTimer(grant.id())) {
					observed.add(ServiceCreditGrantLifecycle.SCHEDULE_EXPIRY);
				}
				if (grant.hold() != null && this.fixtures.statusOf("invoice_discounts", grant.hold()).equals("RELEASED")) {
					observed.add(ServiceCreditGrantLifecycle.RELEASE_HOLDS);
				}
				return new TransitionResult<>(ServiceCreditGrantLifecycle.TABLE.name(), from, event, to, entry.actor(),
						observed);
			})
			.tests();
	}

	/** A grant in the status; an ACTIVE one with a HELD credit hold on an invoice. */
	private record GrantIn(UUID id, UUID customerId, @Nullable InvoiceView invoice, @Nullable UUID hold) {
	}

	private GrantIn grantIn(ServiceCreditGrantStatus status) {
		UUID payer = this.fixtures.newPayer();
		return switch (status) {
			case PENDING_APPROVAL -> new GrantIn(this.fixtures.goodwill(payer, "600.00").id(), payer, null, null);
			case ACTIVE -> {
				ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
				InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
				UUID hold = this.fixtures.applyCredit(invoice, payer, null).panel().discounts().getFirst().id();
				yield new GrantIn(grant.id(), payer, invoice, hold);
			}
			case REJECTED -> {
				ServiceCreditGrantView pending = this.fixtures.goodwill(payer, "600.00");
				inEthiopia(() -> this.creditAdmin.decide(pending.id(), pending.version(), false, "Test note", CHECKER));
				yield new GrantIn(pending.id(), payer, null, null);
			}
			case EXHAUSTED -> {
				ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
				InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
				this.fixtures.applyCredit(invoice, payer, null);
				commit(invoice);
				yield new GrantIn(grant.id(), payer, null, null);
			}
			case EXPIRED -> {
				ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
				this.fixtures.inTransaction(() -> {
					this.counters.lockCreditAccount(payer, PromotionsFixtures.CURRENCY, NOW);
					return this.grants.changeStatus(grant.id(), ServiceCreditGrantLifecycle.Event.EXPIRE,
							PromotionRecords.system(), new ServiceCreditGrantLifecycle.Context(true, false), null, null);
				});
				yield new GrantIn(grant.id(), payer, null, null);
			}
			case REVOKED -> {
				ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
				inEthiopia(() -> this.creditAdmin.revoke(grant.id(), grant.version(), RevocationReason.OTHER, null, CHECKER));
				yield new GrantIn(grant.id(), payer, null, null);
			}
		};
	}

	private boolean hasExpiryTimer(UUID grantId) {
		return inEthiopia(() -> this.timers.findByTarget(TimerTarget.of(ServiceCreditGrants.TARGET_TYPE, grantId)))
			.stream()
			.anyMatch(timer -> timer.action().equals(ServiceCreditGrants.EXPIRY_ACTION));
	}

	/** As the services do: the row, the record's change and its side effect, the flush, then the history. */
	private TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> change(UUID id,
			InvoiceDiscountLifecycle.Event event, Actor actor, InvoiceDiscountLifecycle.Context context) {
		InvoiceDiscountEntity discount = this.discounts.findForUpdate(id).orElseThrow();
		Instant now = this.clock.instant();
		if (event == InvoiceDiscountLifecycle.Event.COMMIT) {
			UUID invoiceId = discount.getInvoiceId();
			PromotionDiscountSource.Committed committed = this.discountSource.commitOne(discount, actor, context,
					(reason, amount) -> this.invoices.issueCreditNote(invoiceId, reason, amount, Actor.system("test"),
							"test"),
					now);
			this.discounts.flush();
			this.discountSource.recordHistory(invoiceId, List.of(committed));
			return committed.result();
		}
		if (event == InvoiceDiscountLifecycle.Event.RESTORE) {
			TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> restored = this.restores
				.restoreOne(discount, actor, now);
			this.discounts.flush();
			this.history.recordTransition(InvoiceDiscountLifecycle.RECORD_TYPE, id, ETHIOPIA, restored,
					PromotionRecords.sourceOf(actor), null, now);
			return restored;
		}
		DiscountReleaseReason reason = switch (event) {
			case REMOVE -> DiscountReleaseReason.REMOVED;
			case EXPIRE -> DiscountReleaseReason.HOLD_EXPIRED;
			default -> DiscountReleaseReason.REPLACED;
		};
		TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> result = this.releases
			.releaseOne(discount, reason, event, actor, context, now);
		this.discounts.flush();
		this.releases.recordHistory(List.of(new DiscountReleases.Released(discount, result)), reason, actor);
		return result;
	}

	private UUID promotionIn(PromotionStatus status) {
		PromotionTerms terms = PromotionsFixtures.code(PromotionsFixtures.uniqueCode("TABLE"), 10, 1,
				NOW.plus(Duration.ofDays(30)));
		return switch (status) {
			case DRAFT -> this.fixtures.draft(terms).id();
			case PENDING_APPROVAL -> this.fixtures.pending(terms).id();
			case ACTIVE -> this.fixtures.active(terms).id();
			case PAUSED -> {
				PromotionView active = this.fixtures.active(terms);
				yield inEthiopia(() -> this.admin.pause(active.id(), active.version(), null, CHECKER)).id();
			}
			case ENDED -> {
				PromotionView draft = this.fixtures.draft(terms);
				yield inEthiopia(() -> this.admin.end(draft.id(), draft.version(), null, CHECKER)).id();
			}
		};
	}

	private UUID discountIn(InvoiceDiscountStatus status) {
		String held = requireCode();
		UUID payer = this.fixtures.newPayer();
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		UUID id = this.fixtures.apply(invoice, payer, held).panel().discounts().getFirst().id();
		switch (status) {
			case HELD -> {
			}
			case APPLIED -> commit(invoice);
			case RELEASED -> inEthiopia(
					() -> this.context.getBean(CheckoutDiscountService.class).remove(invoice.id(), id, payer));
			case RESTORED -> {
				// Applied, then the invoice is voided before anything is paid (Q12).
				commit(invoice);
				InvoiceView current = inEthiopia(() -> this.invoices.get(invoice.id()));
				inEthiopia(() -> this.invoices.issueCreditNote(invoice.id(),
						com.homeservice.api.billing.CreditNoteReason.CORRECTION, current.balance(), Actor.system("test"),
						"test"));
				org.awaitility.Awaitility.await()
					.atMost(Duration.ofSeconds(30))
					.until(() -> this.fixtures.statusOf("invoice_discounts", id).equals("RESTORED"));
			}
		}
		assertThat(this.fixtures.statusOf("invoice_discounts", id)).isEqualTo(status.name());
		return id;
	}

	private void commit(InvoiceView invoice) {
		this.fixtures.inTransaction(() -> {
			InvoiceView current = this.invoices.get(invoice.id());
			HeldDiscounts counted = this.discountSource.heldDiscounts(current);
			return this.discountSource.commitHeld(current, counted, (reason, amount) -> this.invoices
				.issueCreditNote(invoice.id(), reason, amount, Actor.system("test"), "test"));
		});
	}

	private String requireCode() {
		if (this.code == null) {
			String made = PromotionsFixtures.uniqueCode("TABLE");
			this.codeId = this.fixtures.active(PromotionsFixtures.code(made, 1000, 1, NOW.plus(Duration.ofDays(30)))).id();
			this.code = made;
		}
		return this.code;
	}

	private UUID requireCodeId() {
		requireCode();
		return java.util.Objects.requireNonNull(this.codeId);
	}

	private StatusHistoryEntry lastEntry(String recordType, UUID id, int entriesBefore, String from, Enum<?> event) {
		List<StatusHistoryEntry> timeline = timeline(recordType, id);
		assertThat(timeline).hasSize(entriesBefore + 1);
		StatusHistoryEntry entry = timeline.getLast();
		assertThat(entry.previousStatus()).isEqualTo(from);
		assertThat(entry.event()).isEqualToIgnoringCase(event.name());
		return entry;
	}

	private List<StatusHistoryEntry> timeline(String recordType, UUID recordId) {
		return inEthiopia(() -> this.history.timeline(ETHIOPIA, recordType, recordId));
	}

	/** Lets the table's rejection through, as the generated tests expect it. */
	private static <T> T unwrapRejection(Supplier<T> operation) {
		try {
			return operation.get();
		}
		catch (PromotionStateConflictException conflict) {
			if (conflict.getCause() instanceof TransitionRejectedException rejection) {
				throw rejection;
			}
			throw conflict;
		}
	}

}
