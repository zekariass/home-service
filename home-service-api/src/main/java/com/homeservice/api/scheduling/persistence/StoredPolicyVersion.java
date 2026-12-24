package com.homeservice.api.scheduling.persistence;

import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.scheduling.policy.PolicyVersion;

/** A policy version an agreement holds: a row of {@code agreement_policies}. */
@Embeddable
public class StoredPolicyVersion {

	@Column(name = "config_type", nullable = false)
	private String configType;

	@Column(name = "config_key", nullable = false)
	private String configKey;

	@Column(name = "config_number", nullable = false)
	private int configNumber;

	@Column(name = "content_hash", nullable = false)
	private String contentHash;

	/** For JPA. */
	protected StoredPolicyVersion() {
		this.configType = "";
		this.configKey = "";
		this.contentHash = "";
	}

	StoredPolicyVersion(PolicyVersion version) {
		Objects.requireNonNull(version, "version");
		this.configType = version.ref().type();
		this.configKey = version.ref().key();
		this.configNumber = version.ref().number();
		this.contentHash = version.contentHash();
	}

	public PolicyVersion toPolicyVersion() {
		return new PolicyVersion(new ConfigVersionRef(this.configType, this.configKey, this.configNumber),
				this.contentHash);
	}

}
