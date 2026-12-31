package com.homeservice.api.training.persistence;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lock per provider in training (training.yaml, "COMPLETIONS, CERTIFICATION PATHS AND AWARDS":
 * "evaluations of one provider are serialised"): a PostgreSQL transaction-scoped advisory lock,
 * held until the caller's transaction ends. Everything that issues or submits a provider's
 * attempts, records their lesson views or evaluates their completions takes it first, so two
 * requests of one provider are handled one after the other, and the checks before an insert
 * (one open attempt, one completion, a lesson recorded once) see each other's results.
 */
@Component
public class ProviderTrainingLocks {

	/** First key of the advisory locks this class takes ('TRNG'), to keep them apart from others. */
	static final int LOCK_CLASS = 0x54524E47;

	private final JdbcClient jdbc;

	ProviderTrainingLocks(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Takes the provider's lock for the current transaction, waiting while another holds it. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lock(UUID providerId) {
		this.jdbc.sql("select pg_advisory_xact_lock(:lockClass, hashtext(:providerId))")
			.param("lockClass", LOCK_CLASS)
			.param("providerId", providerId.toString())
			.query((rs, row) -> 1)
			.list();
	}

}
