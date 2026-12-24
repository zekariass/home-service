package com.homeservice.api.markets.persistence;

import java.time.ZoneId;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

}
