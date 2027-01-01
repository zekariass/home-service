package com.homeservice.api.ledger;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.ledger.persistence.PayoutJdbcRepository;
import com.homeservice.api.markets.PayoutsSettings;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.provider.ProviderSelfService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Providers' payout methods (ledger.yaml PAYOUTS, PAYOUT METHOD STATES, ACCOUNT NUMBERS ARE
 * SENSITIVE, COOLING-OFF): the market's payout channels, a provider's methods, and adding one.
 * <p>
 * <b>Account numbers</b> go in once, with {@link #addMyMethod}, and never come out: every view has
 * only the last four characters. The full number is compared with a retry's in the database and is
 * never in the StatusHistory, an event, an exception or a log.
 * <p>
 * <b>Step-up.</b> Adding a method needs a fresh step-up (Design §15.10), which the web layer checks
 * before calling {@link #addMyMethod}.
 * <p>
 * <b>Lock order</b> of {@link #addMyMethod}: (K) the Idempotency-Key row; (M) the provider's ACTIVE
 * method; then StatusHistory.
 * <p>
 * OPEN-QUESTION: (P1.F2-C, ledger.yaml Q6) VERIFYING A PAYOUT METHOD: see {@link PayoutPolicy}. The
 * security notice to every channel the provider has is communications' (Follow-ups): the
 * {@link PayoutMethodAdded} event it needs is published.
 * <p>
 * Works in the caller's market ({@link MarketScope}).
 */
@Service
public class PayoutMethodService {

	static final String SOURCE = "provider-app";

	static final String ADD_OPERATION = "ledger.add-payout-method";

	private static final Pattern ACCOUNT_NUMBER = Pattern.compile("[+]?[A-Za-z0-9]{6,34}");

	private final PayoutJdbcRepository payouts;

	private final PayoutChannels channels;

	private final PayoutProperties properties;

	private final ProviderSelfService providers;

	private final ProviderDirectory directory;

	private final StatusHistory statusHistory;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	PayoutMethodService(PayoutJdbcRepository payouts, PayoutChannels channels, PayoutProperties properties,
			ProviderSelfService providers, ProviderDirectory directory, StatusHistory statusHistory,
			ApplicationEventPublisher events, Clock clock) {
		this.payouts = payouts;
		this.channels = channels;
		this.properties = properties;
		this.providers = providers;
		this.directory = directory;
		this.statusHistory = statusHistory;
		this.events = events;
		this.clock = clock;
	}

	/** The market's ENABLED payout channels, in their configured order. */
	@Transactional(readOnly = true)
	public List<PayoutChannelView> channels() {
		return this.channels.enabled();
	}

	/** One page of the signed-in provider's payout methods, the ACTIVE one first. */
	@Transactional(readOnly = true)
	public PayoutPage<PayoutMethodView> myMethods(UUID accountId, @Nullable String cursor, int limit) {
		UUID marketId = MarketScope.require();
		EarningCursor.Position after = EarningCursor.position(cursor);
		return providerOf(accountId).map(providerId -> page(marketId, providerId, after, limit))
			.orElse(new PayoutPage<>(List.of(), null));
	}

	/** @throws EarningProviderNotFoundException for a provider not in the market */
	@Transactional(readOnly = true)
	public PayoutPage<PayoutMethodView> methodsOf(UUID providerId, @Nullable String cursor, int limit) {
		UUID marketId = MarketScope.require();
		EarningCursor.Position after = EarningCursor.position(cursor);
		if (this.directory.find(providerId).isEmpty()) {
			throw new EarningProviderNotFoundException();
		}
		return page(marketId, providerId, after, limit);
	}

	/**
	 * Adds the provider's new ACTIVE payout method, usable after the cooling-off, and replaces the
	 * previous ACTIVE one. A retry with the same Idempotency-Key and the same input returns the
	 * method the first request created.
	 * @throws PayoutNotPermittedException for an account without a provider record
	 * @throws PayoutInvalidInputException for a channel, institution, name or number not accepted
	 * @throws PayoutIdempotencyKeyReusedException for a key used before with another input
	 */
	@Transactional
	public PayoutMethodView addMyMethod(UUID accountId, String idempotencyKey, NewPayoutMethod input) {
		UUID marketId = MarketScope.require();
		UUID providerId = providerOf(accountId)
			.orElseThrow(() -> new PayoutNotPermittedException("The account has no provider record"));
		Instant now = this.clock.instant();
		UUID methodId = UuidV7.next();
		// (K) A repeated key waits here for the first request, then finds the method it created.
		if (!this.payouts.claimKey(marketId, accountId, ADD_OPERATION, idempotencyKey, methodId, now)) {
			UUID earlier = this.payouts.keyRecord(marketId, accountId, ADD_OPERATION, idempotencyKey)
				.orElseThrow(() -> new IllegalStateException("An Idempotency-Key without its record"));
			if (!this.payouts.sameMethodInput(marketId, earlier, providerId, input)) {
				throw new PayoutIdempotencyKeyReusedException();
			}
			return this.payouts.findMethod(marketId, earlier)
				.orElseThrow(() -> new IllegalStateException("An Idempotency-Key's method is missing"));
		}
		// A refusal rolls the key's claim back, so a corrected retry may use the key again.
		PayoutChannelView channel = validate(input);
		Actor actor = Actor.provider(accountId.toString());
		// (M) The ACTIVE method, if any, is replaced in the same transaction.
		Optional<PayoutMethodView> active = this.payouts.lockActiveMethod(marketId, providerId);
		if (active.isPresent()) {
			PayoutMethodView previous = active.get();
			TransitionResult<PayoutMethodStatus, PayoutMethodEvent> replaced;
			try {
				replaced = PayoutMethodTransitions.TABLE.apply(previous.status(), PayoutMethodEvent.REPLACE, actor,
						new PayoutMethodTransitions.Context());
			}
			catch (TransitionRejectedException ex) {
				throw new IllegalStateException("An ACTIVE payout method could not be replaced", ex);
			}
			if (!this.payouts.replaceMethod(marketId, previous.id(), previous.version(), now)) {
				throw new OptimisticLockingFailureException(
						"Payout method " + previous.id() + " changed concurrently");
			}
			this.statusHistory.recordTransition(PayoutMethodTransitions.RECORD_TYPE, previous.id(), marketId, replaced,
					SOURCE, null, now);
		}
		Instant usableFrom = now.plus(this.properties.policyFor(marketId).payoutMethodCoolingOff());
		this.payouts.insertMethod(methodId, marketId, providerId, input, channel.kind(), accountId, usableFrom, now);
		this.statusHistory.recordTransition(StatusChange.created(PayoutMethodTransitions.RECORD_TYPE, methodId,
				marketId, PayoutMethodStatus.ACTIVE, PayoutMethodTransitions.ADD, actor, SOURCE, null, now));
		this.events.publishEvent(new PayoutMethodAdded(UuidV7.next(), marketId, methodId, providerId));
		return this.payouts.findMethod(marketId, methodId)
			.orElseThrow(() -> new IllegalStateException("The new payout method is missing"));
	}

	private PayoutChannelView validate(NewPayoutMethod input) {
		PayoutChannelView channel = this.channels.enabled(input.channelCode())
			.orElseThrow(() -> new PayoutInvalidInputException("/channelCode", PayoutInvalidInputException.UNKNOWN_CHANNEL));
		if (channel.institutionRequired()) {
			if (input.institutionCode() == null) {
				throw new PayoutInvalidInputException("/institutionCode",
						PayoutInvalidInputException.INSTITUTION_REQUIRED);
			}
			if (channel.institutions().stream().noneMatch(known -> known.code().equals(input.institutionCode()))) {
				throw new PayoutInvalidInputException("/institutionCode",
						PayoutInvalidInputException.UNKNOWN_INSTITUTION);
			}
		}
		else if (input.institutionCode() != null) {
			throw new PayoutInvalidInputException("/institutionCode", PayoutInvalidInputException.UNKNOWN_INSTITUTION);
		}
		String name = input.accountName();
		if (name.isBlank()) {
			throw new PayoutInvalidInputException("/accountName", PayoutInvalidInputException.REQUIRED);
		}
		if (name.length() > 100 || BankFileFormat.startsFormula(name) || name.charAt(0) == '\n') {
			throw new PayoutInvalidInputException("/accountName", PayoutInvalidInputException.INVALID);
		}
		String number = input.accountNumber();
		if (!ACCOUNT_NUMBER.matcher(number).matches()
				|| (number.startsWith("+") && channel.kind() != PayoutsSettings.Kind.MOBILE_MONEY)) {
			throw new PayoutInvalidInputException("/accountNumber", PayoutInvalidInputException.INVALID);
		}
		// OPEN-QUESTION: (P1.F2-C, ledger.yaml ACCOUNT NUMBERS) the channel's adapter checking the
		// number's format (422 invalid) comes with the adapters (P1.F2-2, Follow-ups).
		return channel;
	}

	private PayoutPage<PayoutMethodView> page(UUID marketId, UUID providerId, EarningCursor.@Nullable Position after,
			int limit) {
		List<PayoutMethodView> found = this.payouts.methodsPage(marketId, providerId,
				(after != null) ? after.workCompletedAt() : null, (after != null) ? after.id() : null, limit + 1);
		if (found.size() <= limit) {
			return new PayoutPage<>(found, null);
		}
		List<PayoutMethodView> items = found.subList(0, limit);
		PayoutMethodView last = items.getLast();
		return new PayoutPage<>(items, EarningCursor.encode(last.createdAt() + "|" + last.id()));
	}

	private Optional<UUID> providerOf(UUID accountId) {
		try {
			return Optional.of(this.providers.recordOf(accountId));
		}
		catch (ProviderNotFoundException ex) {
			return Optional.empty();
		}
	}

}
