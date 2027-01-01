package com.homeservice.api.ledger;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.ledger.persistence.EarningJdbcRepository;
import com.homeservice.api.ledger.persistence.EarningJdbcRepository.EarningPosting;
import com.homeservice.api.ledger.persistence.EarningJdbcRepository.TipPosting;
import com.homeservice.api.ledger.persistence.PayoutJdbcRepository;
import com.homeservice.api.ledger.persistence.PayoutJdbcRepository.PaidItem;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.provider.ProviderSelfService;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;

/**
 * A provider's earnings, balances and pay statements (ledger.yaml, BALANCES and PAY STATEMENTS):
 * for the signed-in provider, who sees only their own records (another provider's earning is 404),
 * and for staff, who read any provider's statements in the market.
 * <p>
 * A pay statement is built from the immutable ledger entries each time it is read: every accrual
 * and reversal of the provider's earnings, every tip credited to them and every payout item of
 * theirs confirmed PAID (a PAYOUT line, not part of the net), in the market's currency, in the
 * period in which the ledger recorded it. A CLOSED period's statement therefore never
 * changes.
 * <p>
 * OPEN-QUESTION: (P1.F0-C, ledger.yaml Q6) the statement period. Placeholder: the calendar month in
 * the market's time zone ({@link PayStatementPeriod#CALENDAR_MONTH}, ILLUSTRATIVE), the only period
 * there is, so every period keeps its boundaries. A second period kind would need the date it takes
 * effect from, so that periods already started keep theirs (ledger.yaml STABLE PERIODS).
 * <p>
 * Tip refunds (TIP_REFUNDED lines) are not listed yet: the ledger has no posting rule for a tip
 * refund (Follow-ups).
 * <p>
 * Works in the caller's market, which {@code X-Market} names.
 */
@Service
public class ProviderEarningsService {

	private final EarningJdbcRepository earnings;

	private final PayoutJdbcRepository payouts;

	private final LedgerService ledger;

	private final ProviderSelfService providers;

	private final ProviderDirectory directory;

	private final MarketService markets;

	private final CurrencyDefinitions currencies;

	private final LedgerProperties properties;

	private final Clock clock;

	ProviderEarningsService(EarningJdbcRepository earnings, PayoutJdbcRepository payouts, LedgerService ledger, ProviderSelfService providers,
			ProviderDirectory directory, MarketService markets, CurrencyDefinitions currencies,
			LedgerProperties properties, Clock clock) {
		this.earnings = earnings;
		this.payouts = payouts;
		this.ledger = ledger;
		this.providers = providers;
		this.directory = directory;
		this.markets = markets;
		this.currencies = currencies;
		this.properties = properties;
		this.clock = clock;
	}

	// The signed-in provider (account IDs)

	/** One page of the provider's earnings, newest work first. */
	@Transactional(readOnly = true)
	public EarningPage myEarnings(UUID accountId, Collection<EarningStatus> statuses, @Nullable String cursor,
			int limit) {
		UUID marketId = MarketScope.require();
		EarningCursor.position(cursor);
		Optional<UUID> providerId = providerOf(accountId);
		if (providerId.isEmpty()) {
			return new EarningPage(List.of(), null);
		}
		return EarningAdminService.page(this.earnings, marketId, providerId.get(), null, statuses, null, cursor, limit);
	}

	/** @throws EarningNotFoundException for an earning of another provider or market */
	@Transactional(readOnly = true)
	public EarningView myEarning(UUID accountId, UUID earningId) {
		UUID marketId = MarketScope.require();
		UUID providerId = providerOf(accountId).orElseThrow(() -> new EarningNotFoundException(earningId));
		return this.earnings.find(marketId, earningId)
			.filter(earning -> earning.providerId().equals(providerId))
			.orElseThrow(() -> new EarningNotFoundException(earningId));
	}

	/** What the platform owes the provider, one item per currency they have earned in. */
	@Transactional(readOnly = true)
	public List<EarningBalanceView> myBalances(UUID accountId) {
		UUID marketId = MarketScope.require();
		return providerOf(accountId).map(providerId -> balances(marketId, providerId)).orElse(List.of());
	}

	/** One page of the provider's pay statements, newest period first. */
	@Transactional(readOnly = true)
	public PayStatementPage myStatements(UUID accountId, @Nullable String cursor, int limit) {
		UUID marketId = MarketScope.require();
		LocalDate before = statementCursor(cursor);
		return providerOf(accountId).map(providerId -> statements(marketId, providerId, before, limit))
			.orElse(new PayStatementPage(List.of(), null));
	}

	/** @throws PayStatementNotFoundException for a date that starts no period, or an empty period */
	@Transactional(readOnly = true)
	public PayStatementView myStatement(UUID accountId, LocalDate periodStart) {
		UUID marketId = MarketScope.require();
		UUID providerId = providerOf(accountId).orElseThrow(PayStatementNotFoundException::new);
		return statement(marketId, providerId, periodStart);
	}

	// Staff (provider IDs)

	/** @throws EarningProviderNotFoundException for a provider not in the market */
	@Transactional(readOnly = true)
	public PayStatementPage statementsOf(UUID providerId, @Nullable String cursor, int limit) {
		UUID marketId = MarketScope.require();
		LocalDate before = statementCursor(cursor);
		requireProvider(providerId);
		return statements(marketId, providerId, before, limit);
	}

	/**
	 * @throws EarningProviderNotFoundException for a provider not in the market
	 * @throws PayStatementNotFoundException for a date that starts no period, or an empty period
	 */
	@Transactional(readOnly = true)
	public PayStatementView statementOf(UUID providerId, LocalDate periodStart) {
		UUID marketId = MarketScope.require();
		requireProvider(providerId);
		return statement(marketId, providerId, periodStart);
	}

	// Building

	private List<EarningBalanceView> balances(UUID marketId, UUID providerId) {
		List<EarningBalanceView> balances = new ArrayList<>();
		for (String currency : this.earnings.currenciesOf(marketId, providerId)) {
			ProviderBalancesView owed = this.ledger.providerBalances(providerId, currency);
			int exponent = this.currencies.require(currency).exponent();
			// What has been paid out to date: the PAID earnings' net and the PAID items' tips
			// (ledger.yaml PROVIDERS, BALANCES).
			Money paid = this.earnings.paidNet(marketId, providerId, currency, exponent)
				.plus(this.payouts.paidTips(marketId, providerId, currency, exponent));
			balances.add(new EarningBalanceView(currency, owed.pending(), owed.available(), owed.inPayout(),
					owed.tips(), paid));
		}
		return balances;
	}

	/**
	 * One page of statements, newest period first: the periods with at least one line are found
	 * first, at most one more than the page, and only the page's periods' lines are read.
	 */
	private PayStatementPage statements(UUID marketId, UUID providerId, @Nullable LocalDate before, int limit) {
		Periods periods = periods();
		Instant beforeAt = (before != null) ? periods.start(before) : null;
		List<LocalDate> starts = switch (periods.period()) {
			case CALENDAR_MONTH -> this.earnings.monthsWithLines(marketId, providerId, periods.currency(),
					periods.zone(), beforeAt, limit + 1);
		};
		if (starts.isEmpty()) {
			return new PayStatementPage(List.of(), null);
		}
		List<LocalDate> page = starts.subList(0, Math.min(limit, starts.size()));
		Map<LocalDate, List<PayStatementLineView>> byPeriod = new HashMap<>();
		for (PayStatementLineView line : lines(marketId, providerId, periods.currency(), periods.start(page.getLast()),
				periods.start(periods.next(page.getFirst())))) {
			byPeriod.computeIfAbsent(periods.startOf(line.recordedAt()), start -> new ArrayList<>()).add(line);
		}
		List<PayStatementView> items = page.stream()
			.map(start -> statement(periods, start, byPeriod.getOrDefault(start, List.of())))
			.toList();
		String nextCursor = (starts.size() > limit) ? EarningCursor.encode(page.getLast().toString()) : null;
		return new PayStatementPage(items, nextCursor);
	}

	private PayStatementView statement(UUID marketId, UUID providerId, LocalDate periodStart) {
		Periods periods = periods();
		if (!periods.startOf(periods.start(periodStart)).equals(periodStart)) {
			throw new PayStatementNotFoundException();
		}
		List<PayStatementLineView> lines = lines(marketId, providerId, periods.currency(), periods.start(periodStart),
				periods.start(periods.next(periodStart)));
		if (lines.isEmpty()) {
			throw new PayStatementNotFoundException();
		}
		return statement(periods, periodStart, lines);
	}

	private PayStatementView statement(Periods periods, LocalDate periodStart, List<PayStatementLineView> lines) {
		String currency = periods.currency();
		Money gross = Money.zero(currency);
		Money withheld = Money.zero(currency);
		Money reversed = Money.zero(currency);
		Money tips = Money.zero(currency);
		for (PayStatementLineView line : lines) {
			switch (line.kind()) {
				case EARNING -> {
					gross = gross.plus(line.earning().gross());
					withheld = withheld.plus(line.earning().withheld());
				}
				case EARNING_REVERSED -> reversed = reversed.plus(line.amount());
				case TIP, TIP_REFUNDED -> tips = tips.plus(line.amount());
				// Not part of the net: a payout pays what was earned before (ledger.yaml PAY STATEMENT).
				case PAYOUT -> {
				}
			}
		}
		LocalDate next = periods.next(periodStart);
		boolean closed = !this.clock.instant().isBefore(periods.start(next));
		return new PayStatementView(periodStart, next.minusDays(1), closed, currency, gross, withheld, reversed, tips,
				gross.minus(withheld).plus(reversed).plus(tips), lines);
	}

	private List<PayStatementLineView> lines(UUID marketId, UUID providerId, String currency, @Nullable Instant from,
			@Nullable Instant to) {
		int exponent = this.currencies.require(currency).exponent();
		List<PayStatementLineView> lines = new ArrayList<>();
		for (EarningPosting posting : this.earnings.postings(marketId, providerId, currency, from, to)) {
			EarningView earning = posting.earning();
			lines.add(posting.reversal()
					? new PayStatementLineView(PayStatementLineKind.EARNING_REVERSED, posting.postedAt(),
							earning.net().negate(), earning, earning.withheld().negate(), null, null)
					: new PayStatementLineView(PayStatementLineKind.EARNING, posting.postedAt(), earning.net(), earning,
							earning.withheld(), null, null));
		}
		for (TipPosting tip : this.earnings.tips(marketId, providerId, currency, exponent, from, to)) {
			lines.add(new PayStatementLineView(PayStatementLineKind.TIP, tip.postedAt(), tip.amount(), null, null,
					tip.referenceId(), null));
		}
		for (PaidItem paid : this.payouts.paidItems(marketId, providerId, currency, exponent, from, to)) {
			lines.add(new PayStatementLineView(PayStatementLineKind.PAYOUT, paid.paidAt(), paid.amount(), null, null,
					null, paid.id()));
		}
		lines.sort(java.util.Comparator.comparing(PayStatementLineView::recordedAt));
		return lines;
	}

	private Periods periods() {
		MarketView market = this.markets.currentMarket();
		PayStatementPeriod period = this.properties.policyFor(market.id()).payStatementPeriod();
		return new Periods(period, market.timeZone(), market.defaultCurrency().code());
	}

	private void requireProvider(UUID providerId) {
		if (this.directory.find(providerId).isEmpty()) {
			throw new EarningProviderNotFoundException();
		}
	}

	private Optional<UUID> providerOf(UUID accountId) {
		try {
			return Optional.of(this.providers.recordOf(accountId));
		}
		catch (ProviderNotFoundException ex) {
			return Optional.empty();
		}
	}

	/** @throws EarningInvalidCursorException for a cursor this API did not issue */
	private static @Nullable LocalDate statementCursor(@Nullable String cursor) {
		String value = EarningCursor.decode(cursor);
		if (value == null) {
			return null;
		}
		try {
			return LocalDate.parse(value);
		}
		catch (DateTimeParseException ex) {
			throw new EarningInvalidCursorException();
		}
	}

	/** The market's statement periods: calendar months of its time zone (Q6). */
	private record Periods(PayStatementPeriod period, ZoneId zone, String currency) {

		LocalDate startOf(Instant instant) {
			return switch (this.period) {
				case CALENDAR_MONTH -> LocalDate.ofInstant(instant, this.zone).withDayOfMonth(1);
			};
		}

		LocalDate next(LocalDate periodStart) {
			return switch (this.period) {
				case CALENDAR_MONTH -> periodStart.plusMonths(1);
			};
		}

		Instant start(LocalDate date) {
			return date.atStartOfDay(this.zone).toInstant();
		}

	}

}
