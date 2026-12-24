package com.homeservice.api.markets.persistence;

import java.time.ZoneId;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.BaseEntity;

/**
 * A market (country). Platform reference data, so it extends {@link BaseEntity}, not
 * {@code MarketScopedEntity}: it is the thing other rows are scoped to.
 * <p>
 * Associations are lazy; repository methods that need them declare an entity graph, so a list of
 * markets is one query rather than one per market.
 */
@Entity
@Table(name = "markets")
public class MarketEntity extends BaseEntity {

	/** ISO 3166-1 alpha-2, for example {@code ET}. */
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "code", nullable = false, length = 2, updatable = false)
	private String code;

	@Column(name = "name", nullable = false)
	private String name;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "default_currency_code", nullable = false)
	private @Nullable CurrencyEntity defaultCurrency;

	/** IANA time zone, for example {@code Africa/Addis_Ababa}. */
	@Column(name = "time_zone", nullable = false)
	private @Nullable ZoneId timeZone;

	@Column(name = "active", nullable = false)
	private boolean active;

	@ManyToMany(fetch = FetchType.LAZY)
	@JoinTable(name = "market_languages", joinColumns = @JoinColumn(name = "market_id"),
			inverseJoinColumns = @JoinColumn(name = "language_code"))
	@OrderBy("code")
	private Set<LanguageEntity> languages = new LinkedHashSet<>();

	/** For JPA. */
	protected MarketEntity() {
		this.code = "";
		this.name = "";
	}

	public String getCode() {
		return code;
	}

	public String getName() {
		return name;
	}

	public CurrencyEntity getDefaultCurrency() {
		return Objects.requireNonNull(defaultCurrency, "defaultCurrency");
	}

	public ZoneId getTimeZone() {
		return Objects.requireNonNull(timeZone, "timeZone");
	}

	public boolean isActive() {
		return active;
	}

	/** Supported languages, ordered by code. */
	public Set<LanguageEntity> getLanguages() {
		return Collections.unmodifiableSet(languages);
	}

}
