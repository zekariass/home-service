package com.homeservice.api.markets.persistence;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.HolidayDateRule;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A public holiday of a market and the rule that dates it (Design §13.2). Market-scoped.
 * Holidays with {@link HolidayDateRule#ANNOUNCED} dates carry the dates administrators have
 * entered ({@code public_holiday_dates}).
 */
@Entity
@Table(name = "public_holidays")
public class PublicHolidayEntity extends MarketScopedEntity {

	/** Stable code, for example {@code MESKEL}. */
	@Column(name = "code", nullable = false, length = 40, updatable = false)
	private String code;

	@Enumerated(EnumType.STRING)
	@Column(name = "date_rule", nullable = false, length = 20)
	private @Nullable HolidayDateRule dateRule;

	/** Month of a fixed rule: 1 to 12 (Gregorian) or 1 to 13 (Ethiopian); {@code null} when announced. */
	@Column(name = "rule_month")
	private @Nullable Integer ruleMonth;

	/** Day of month of a fixed rule; {@code null} when announced. */
	@Column(name = "rule_day")
	private @Nullable Integer ruleDay;

	@Column(name = "active", nullable = false)
	private boolean active;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "public_holiday_names", joinColumns = @JoinColumn(name = "public_holiday_id"))
	private Set<TranslatedName> names = new LinkedHashSet<>();

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "public_holiday_dates", joinColumns = @JoinColumn(name = "public_holiday_id"))
	@Column(name = "observed_on", nullable = false)
	private Set<LocalDate> announcedDates = new LinkedHashSet<>();

	/** For JPA. */
	protected PublicHolidayEntity() {
		this.code = "";
	}

	private PublicHolidayEntity(String code, HolidayDateRule dateRule, @Nullable Integer ruleMonth,
			@Nullable Integer ruleDay) {
		this.code = Objects.requireNonNull(code, "code");
		this.dateRule = dateRule;
		this.ruleMonth = ruleMonth;
		this.ruleDay = ruleDay;
		this.active = true;
	}

	/** A holiday on the same month and day every year, in the Gregorian or the Ethiopian calendar. */
	public static PublicHolidayEntity fixed(String code, HolidayDateRule dateRule, int month, int day) {
		if (dateRule == HolidayDateRule.ANNOUNCED) {
			throw new IllegalArgumentException("A fixed holiday needs a fixed date rule");
		}
		return new PublicHolidayEntity(code, dateRule, month, day);
	}

	/** A holiday whose dates administrators announce each year. */
	public static PublicHolidayEntity announced(String code) {
		return new PublicHolidayEntity(code, HolidayDateRule.ANNOUNCED, null, null);
	}

	public String getCode() {
		return code;
	}

	public HolidayDateRule getDateRule() {
		return Objects.requireNonNull(dateRule, "dateRule");
	}

	public @Nullable Integer getRuleMonth() {
		return ruleMonth;
	}

	public @Nullable Integer getRuleDay() {
		return ruleDay;
	}

	public boolean isActive() {
		return active;
	}

	/** Names by language, in no particular order. */
	public Set<TranslatedName> getNames() {
		return Collections.unmodifiableSet(names);
	}

	/** Sets the name in a language, replacing any earlier one. */
	public void putName(TranslatedName translated) {
		names.removeIf(existing -> existing.getLanguageCode().equals(translated.getLanguageCode()));
		names.add(translated);
	}

	/** The dates administrators have announced, for an {@link HolidayDateRule#ANNOUNCED} holiday. */
	public Set<LocalDate> getAnnouncedDates() {
		return Collections.unmodifiableSet(announcedDates);
	}

	/**
	 * Records an announced date.
	 * @throws IllegalStateException if the holiday has a fixed date rule
	 */
	public void announce(LocalDate date) {
		if (getDateRule() != HolidayDateRule.ANNOUNCED) {
			throw new IllegalStateException(code + " has a fixed date; it takes no announced dates");
		}
		announcedDates.add(Objects.requireNonNull(date, "date"));
	}

}
