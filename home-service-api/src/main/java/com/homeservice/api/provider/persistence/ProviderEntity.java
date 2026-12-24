package com.homeservice.api.provider.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.provider.ApplicationChannel;
import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.provider.ProviderActor;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A provider record (Design §7.2): profile, status and the home location. Its personal data (names,
 * phone number, coordinates) is never logged; {@link #toString()} shows only the ID.
 */
@Entity
@Table(name = "providers")
public class ProviderEntity extends MarketScopedEntity {

	@Column(name = "reference", nullable = false, updatable = false)
	private String reference;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private ProviderStatus status;

	@Column(name = "status_reason")
	private @Nullable String statusReason;

	@Column(name = "status_changed_at", nullable = false)
	private Instant statusChangedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "current_stage")
	private @Nullable PipelineStage currentStage;

	@Enumerated(EnumType.STRING)
	@Column(name = "application_channel", nullable = false, updatable = false)
	private ApplicationChannel applicationChannel;

	@Column(name = "account_id")
	private @Nullable UUID accountId;

	@Column(name = "full_name", nullable = false)
	private String fullName;

	@Column(name = "first_name", nullable = false)
	private String firstName;

	@Column(name = "phone_number", nullable = false)
	private String phoneNumber;

	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "languages", nullable = false)
	private List<String> languages = new ArrayList<>();

	@Column(name = "years_of_experience")
	private @Nullable Integer yearsOfExperience;

	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "applied_category_codes", nullable = false)
	private List<String> appliedCategoryCodes = new ArrayList<>();

	@Column(name = "home_latitude", precision = 8, scale = 6)
	private @Nullable BigDecimal homeLatitude;

	@Column(name = "home_longitude", precision = 9, scale = 6)
	private @Nullable BigDecimal homeLongitude;

	@Column(name = "home_zone_id")
	private @Nullable UUID homeZoneId;

	@Column(name = "home_location_updated_at")
	private @Nullable Instant homeLocationUpdatedAt;

	@Column(name = "intake_note", updatable = false)
	private @Nullable String intakeNote;

	@Enumerated(EnumType.STRING)
	@Column(name = "created_by_type", nullable = false, updatable = false)
	private ProviderActor.@Nullable Type createdByType;

	@Column(name = "created_by_staff_id", updatable = false)
	private @Nullable UUID createdByStaffId;

	protected ProviderEntity() {
		this.reference = "";
		this.status = ProviderStatus.APPLICANT;
		this.statusChangedAt = Instant.EPOCH;
		this.applicationChannel = ApplicationChannel.APP;
		this.fullName = "";
		this.firstName = "";
		this.phoneNumber = "";
	}

	public ProviderEntity(String reference, ApplicationChannel applicationChannel, String fullName, String firstName,
			String phoneNumber, List<String> languages, @Nullable Integer yearsOfExperience,
			List<String> appliedCategoryCodes, @Nullable String intakeNote, ProviderActor createdBy, Instant createdAt) {
		this.reference = Objects.requireNonNull(reference, "reference");
		this.status = ProviderStatus.APPLICANT;
		this.statusChangedAt = Objects.requireNonNull(createdAt, "createdAt");
		this.applicationChannel = Objects.requireNonNull(applicationChannel, "applicationChannel");
		this.fullName = Objects.requireNonNull(fullName, "fullName");
		this.firstName = Objects.requireNonNull(firstName, "firstName");
		this.phoneNumber = Objects.requireNonNull(phoneNumber, "phoneNumber");
		this.languages = new ArrayList<>(languages);
		this.yearsOfExperience = yearsOfExperience;
		this.appliedCategoryCodes = new ArrayList<>(appliedCategoryCodes);
		this.intakeNote = intakeNote;
		this.createdByType = createdBy.type();
		this.createdByStaffId = createdBy.staffId();
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public String getReference() {
		return reference;
	}

	public ProviderStatus getStatus() {
		return status;
	}

	public @Nullable String getStatusReason() {
		return statusReason;
	}

	public Instant getStatusChangedAt() {
		return statusChangedAt;
	}

	public @Nullable PipelineStage getCurrentStage() {
		return currentStage;
	}

	public ApplicationChannel getApplicationChannel() {
		return applicationChannel;
	}

	public @Nullable UUID getAccountId() {
		return accountId;
	}

	public String getFullName() {
		return fullName;
	}

	public String getFirstName() {
		return firstName;
	}

	public String getPhoneNumber() {
		return phoneNumber;
	}

	public List<String> getLanguages() {
		return List.copyOf(languages);
	}

	public @Nullable Integer getYearsOfExperience() {
		return yearsOfExperience;
	}

	public List<String> getAppliedCategoryCodes() {
		return List.copyOf(appliedCategoryCodes);
	}

	public @Nullable BigDecimal getHomeLatitude() {
		return homeLatitude;
	}

	public @Nullable BigDecimal getHomeLongitude() {
		return homeLongitude;
	}

	public @Nullable UUID getHomeZoneId() {
		return homeZoneId;
	}

	public @Nullable Instant getHomeLocationUpdatedAt() {
		return homeLocationUpdatedAt;
	}

	public boolean hasHomeLocation() {
		return homeLatitude != null;
	}

	public ProviderActor getCreatedBy() {
		return ActorColumns.of(createdByType, createdByStaffId);
	}

	/** Moves to a new status, with the internal reason of the change. Call only with a transition's result. */
	public void changeStatus(ProviderStatus status, @Nullable String reason, Instant at) {
		this.status = Objects.requireNonNull(status, "status");
		this.statusReason = reason;
		this.statusChangedAt = Objects.requireNonNull(at, "at");
	}

	public void moveToStage(@Nullable PipelineStage stage) {
		this.currentStage = stage;
	}

	public void rename(String fullName, String firstName) {
		this.fullName = Objects.requireNonNull(fullName, "fullName");
		this.firstName = Objects.requireNonNull(firstName, "firstName");
	}

	public void changePhoneNumber(String phoneNumber) {
		this.phoneNumber = Objects.requireNonNull(phoneNumber, "phoneNumber");
	}

	public void changeLanguages(List<String> languages) {
		this.languages = new ArrayList<>(languages);
	}

	public void changeYearsOfExperience(@Nullable Integer years) {
		this.yearsOfExperience = years;
	}

	public void changeAppliedCategories(List<String> categoryCodes) {
		this.appliedCategoryCodes = new ArrayList<>(categoryCodes);
	}

	/** Sets the home location, rounded by the caller to 6 decimal places, and the zone it falls in. */
	public void moveHome(BigDecimal latitude, BigDecimal longitude, @Nullable UUID zoneId, Instant at) {
		this.homeLatitude = Objects.requireNonNull(latitude, "latitude");
		this.homeLongitude = Objects.requireNonNull(longitude, "longitude");
		this.homeZoneId = zoneId;
		this.homeLocationUpdatedAt = Objects.requireNonNull(at, "at");
	}

	public void removeHome() {
		this.homeLatitude = null;
		this.homeLongitude = null;
		this.homeZoneId = null;
		this.homeLocationUpdatedAt = null;
	}

	@Override
	public String toString() {
		return "ProviderEntity[id=" + getId() + "]";
	}

}
