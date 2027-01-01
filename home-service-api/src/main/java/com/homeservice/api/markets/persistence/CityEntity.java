package com.homeservice.api.markets.persistence;

import java.time.ZoneId;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A city a market serves. Market-scoped: it extends {@link MarketScopedEntity}, so queries only
 * see the current market's cities and a new city belongs to the current market. Note that the
 * constructor takes no market: the market comes from the scope, never from the caller.
 */
@Entity
@Table(name = "cities")
public class CityEntity extends MarketScopedEntity {

	@Column(name = "name", nullable = false)
	private String name;

	/** IANA time zone of the city, for example {@code Africa/Addis_Ababa}. */
	@Column(name = "time_zone", nullable = false)
	private @Nullable ZoneId timeZone;

	@Column(name = "active", nullable = false)
	private boolean active;

	/** Translated names, one per language ({@code city_names}). {@link #getName()} is the English reference name. */
	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "city_names", joinColumns = @JoinColumn(name = "city_id"))
	private Set<TranslatedName> names = new LinkedHashSet<>();

	/** For JPA. */
	protected CityEntity() {
		this.name = "";
	}

	public CityEntity(String name, ZoneId timeZone, boolean active) {
		this.name = Objects.requireNonNull(name, "name");
		this.timeZone = Objects.requireNonNull(timeZone, "timeZone");
		this.active = active;
	}

	public String getName() {
		return name;
	}

	public ZoneId getTimeZone() {
		return Objects.requireNonNull(timeZone, "timeZone");
	}

	public boolean isActive() {
		return active;
	}

	public void rename(String name) {
		this.name = Objects.requireNonNull(name, "name");
	}

	/** Moves the city to another IANA time zone. */
	public void moveToTimeZone(ZoneId timeZone) {
		this.timeZone = Objects.requireNonNull(timeZone, "timeZone");
	}

	/** Serves the city again (markets.yaml updateAdminCity). */
	public void activate() {
		this.active = true;
	}

	/** Stops serving the city; records that name it keep it (markets.yaml updateAdminCity). */
	public void deactivate() {
		this.active = false;
	}

	/** Replaces every translated name. */
	public void replaceNames(Collection<TranslatedName> translated) {
		names.clear();
		names.addAll(translated);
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

}
