package com.homeservice.api.markets;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.markets.MarketSetupException.InputError;
import com.homeservice.api.markets.persistence.CurrencyRepository;
import com.homeservice.api.markets.persistence.LanguageRepository;
import com.homeservice.api.markets.persistence.LanguageEntity;
import com.homeservice.api.markets.persistence.MarketEntity;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Market set-up in Admin, first slice (markets.yaml, MARKET SET-UP IN ADMIN; Plan P1.Y1): the
 * platform reference data, the markets of this cell in every status, and creating a DRAFT market
 * with version 1 of its {@code general} section. Permissions as {@link MarketSetupAccess} says.
 */
@Service
public class MarketSetupService {

	static final String SOURCE = "admin-console";

	private static final String CREATE_OPERATION = "createAdminMarket";

	private final MarketRepository markets;

	private final CurrencyRepository currencies;

	private final LanguageRepository languages;

	private final GeneralSettingsRules rules;

	private final MarketSetupAccess access;

	private final MarketSetupIdempotency idempotency;

	private final ConfigVersions versions;

	private final ConfigType general;

	private final StatusHistory history;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final JdbcClient jdbc;

	private final Clock clock;

	private final TransactionTemplate transactions;

	MarketSetupService(MarketRepository markets, CurrencyRepository currencies, LanguageRepository languages,
			GeneralSettingsRules rules, MarketSetupAccess access, MarketSetupIdempotency idempotency,
			ConfigVersions versions, @Qualifier(MarketSetupConfiguration.GENERAL_TYPE_BEAN) ConfigType general,
			StatusHistory history, AuditLog audit, ApplicationEventPublisher events, JdbcClient jdbc, Clock clock,
			TransactionTemplate transactions) {
		this.markets = markets;
		this.currencies = currencies;
		this.languages = languages;
		this.rules = rules;
		this.access = access;
		this.idempotency = idempotency;
		this.versions = versions;
		this.general = general;
		this.history = history;
		this.audit = audit;
		this.events = events;
		this.jdbc = jdbc;
		this.clock = clock;
		this.transactions = transactions;
	}

	/** Every currency of the platform reference data, by code. Any signed-in staff user. */
	@Transactional(readOnly = true)
	public List<CurrencyView> currencies() {
		this.access.staff();
		return this.currencies.findAllByOrderByCode().stream().map(MarketViews::of).toList();
	}

	/** Every language of the platform reference data, by code. Any signed-in staff user. */
	@Transactional(readOnly = true)
	public List<LanguageView> languages() {
		this.access.staff();
		return this.languages.findAllByOrderByCode().stream().map(MarketViews::of).toList();
	}

	/**
	 * The markets of this cell the caller may see, by code, optionally in one status: those in which
	 * they hold {@code markets.view-setup}, or all for a holder of {@code markets.create-markets} and
	 * for the owner account. A platform-wide read: it needs no current market.
	 */
	@Transactional(readOnly = true)
	public List<AdminMarketView> markets(Optional<MarketStatus> status) {
		this.access.staff();
		boolean all = this.access.isOwnerAccount() || this.access.canCreateMarkets();
		Set<UUID> visible = all ? Set.of() : this.access.marketsWhereHeldViewSetup();
		Map<UUID, UUID> pending = pendingRequests();
		return this.markets.findAllByOrderByCode()
			.stream()
			.filter(market -> all || visible.contains(market.getId()))
			.filter(market -> status.isEmpty() || MarketStatus.of(market.isActive()) == status.get())
			.map(market -> view(market, pending.get(market.getId())))
			.toList();
	}

	/**
	 * The current market as staff see it: {@code markets.view-setup} in it, a holder of
	 * {@code markets.create-markets} (who sees every market of the cell, as in {@link #markets}), or the
	 * owner account while it has a PENDING go-live request.
	 */
	@Transactional(readOnly = true)
	public AdminMarketView market() {
		UUID marketId = MarketScope.require();
		this.access.staff();
		MarketEntity market = this.markets.findWithConfigurationById(marketId)
			.orElseThrow(() -> MarketSetupException.notFound("No market of this cell has this code."));
		UUID pending = pendingRequests().get(marketId);
		MarketStatus status = MarketStatus.of(market.isActive());
		if (!this.access.holds(status, MarketSetupAccess.VIEW_SETUP) && !this.access.canCreateMarkets()
				&& !(pending != null && this.access.isOwnerAccount())) {
			throw MarketSetupException.permissionDenied();
		}
		return view(market, pending);
	}

	/** A market of this cell by code, in any status. */
	@Transactional(readOnly = true)
	public Optional<UUID> findMarketId(String code) {
		return this.markets.findIdByCode(code);
	}

	/**
	 * Creates a DRAFT market (markets.yaml createAdminMarket) with the current market's ID, which the
	 * caller chose ({@link UuidV7#next()}) and entered as the scope of the market to be. Publishes
	 * version 1 of its {@code general} section at once, records its status and audits it. A repeated
	 * call with the same Idempotency-Key returns the market it created.
	 * @return the market's ID
	 */
	public UUID createMarket(String code, GeneralSettings settings, IdempotentCall call) {
		UUID newMarketId = MarketScope.require();
		UUID staff = this.access.staff();
		if (!this.access.canCreateMarkets()) {
			throw MarketSetupException.permissionDenied();
		}
		MarketSetupIdempotency.Claim claim = new MarketSetupIdempotency.Claim(staff, CREATE_OPERATION, call.key(),
				call.requestHash());
		try {
			return this.idempotency.execute(claim, () -> {
				List<InputError> errors = new java.util.ArrayList<>(this.rules.problems(settings, "/general"));
				if (this.markets.existsByCode(code)) {
					errors.addFirst(new InputError("/code", "code_taken"));
				}
				if (!errors.isEmpty()) {
					throw MarketSetupException.invalid("The market is not acceptable.", errors);
				}
				return Objects.requireNonNull(this.transactions
					.execute(transaction -> insert(newMarketId, code, settings, staff, claim)));
			});
		}
		catch (DuplicateKeyException ex) {
			if (this.markets.existsByCode(code)) {
				throw MarketSetupException.invalid("The market is not acceptable.", "/code", "code_taken");
			}
			throw ex;
		}
	}

	private UUID insert(UUID marketId, String code, GeneralSettings settings, UUID staff,
			MarketSetupIdempotency.Claim claim) {
		Instant now = this.clock.instant();
		Timestamp at = Timestamp.from(now);
		// The markets table is platform-wide (no market_id), so this insert names every column itself.
		this.jdbc.sql("""
				insert into markets (id, code, name, default_currency_code, time_zone, active, version, created_at,
				updated_at, live_since, created_by, default_language_code)
				values (:id, :code, :name, :currency, :timeZone, false, 0, :at, :at, null, :createdBy, :language)""")
			.param("id", marketId)
			.param("code", code)
			.param("name", settings.name())
			.param("currency", settings.defaultCurrency())
			.param("timeZone", settings.timeZone())
			.param("at", at)
			.param("createdBy", staff)
			.param("language", settings.defaultLanguage())
			.update();
		for (int position = 0; position < settings.languages().size(); position++) {
			this.jdbc.sql("insert into market_languages (market_id, language_code, position) values (:id, :language, :position)")
				.param("id", marketId)
				.param("language", settings.languages().get(position))
				.param("position", position)
				.update();
		}
		this.idempotency.record(claim, marketId, marketId);
		Actor actor = Actor.staff(staff.toString());
		ConfigAction action = ConfigAction.by(actor, SOURCE);
		ConfigVersion draft = this.versions.createDraft(this.general, MarketSetupConfiguration.KEY,
				ConfigContent.from(settings), "Created with the market", action);
		ConfigVersion published = this.versions.publish(this.general, draft.id(), null, action);
		this.history.recordTransition(StatusChange.created(MarketSetupTables.MARKET_RECORD, marketId, marketId,
				MarketStatus.DRAFT, "CREATE", actor, SOURCE, null, now));
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("code", code);
		details.put("defaultCurrency", settings.defaultCurrency());
		details.put("timeZone", settings.timeZone());
		details.put("languages", settings.languages());
		details.put("general", published.ref().toString());
		this.audit.append(new AuditRecord(actor, "markets.market.created", MarketSetupTables.MARKET_RECORD,
				marketId.toString(), marketId, details));
		this.events.publishEvent(new MarketCreated(UuidV7.next(), marketId, code));
		return marketId;
	}

	/** The PENDING go-live request of each market that has one. Reads every market of the cell. */
	private Map<UUID, UUID> pendingRequests() {
		return this.jdbc.sql("select market_id, id from go_live_requests where status = 'PENDING'")
			.query((row, number) -> Map.entry(row.getObject("market_id", UUID.class), row.getObject("id", UUID.class)))
			.list()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

	static AdminMarketView view(MarketEntity market, @org.jspecify.annotations.Nullable UUID pendingRequest) {
		return new AdminMarketView(Objects.requireNonNull(market.getId()), market.getCode(), market.getName(),
				MarketStatus.of(market.isActive()), market.getDefaultCurrency().getCode(),
				market.getLanguages().stream().map(LanguageEntity::getCode).toList(),
				market.getDefaultLanguage().getCode(), market.getTimeZone().getId(), market.getLiveSince(),
				pendingRequest, Objects.requireNonNull(market.getCreatedAt()), market.getCreatedBy());
	}

}
