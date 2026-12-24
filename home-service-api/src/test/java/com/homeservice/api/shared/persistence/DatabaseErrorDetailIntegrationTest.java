package com.homeservice.api.shared.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;

/**
 * Proves that a constraint violation's message never carries the row's values (AGENTS.md section
 * 7, personal data never in logs). The PostgreSQL driver copies the server's error detail, "Failing
 * row contains (...)", into the exception message unless {@code logServerErrorDetail} is off; that
 * message is what Hibernate and the error handler log.
 */
@IntegrationTest
class DatabaseErrorDetailIntegrationTest {

	private static final String FAKE_ADDRESS = "Example Secret Lane 42";

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transactions;

	@Test
	void aConstraintViolationKeepsTheRowOutOfTheMessage() {
		assertThatThrownBy(() -> this.transactions.executeWithoutResult(status -> {
			// A temporary table lives only on this transaction's connection and needs no migration.
			this.jdbc.sql("""
					CREATE TEMPORARY TABLE error_detail_probe (
					    address text NOT NULL CHECK (length(address) < 5)
					) ON COMMIT DROP
					""").update();
			this.jdbc.sql("INSERT INTO error_detail_probe (address) VALUES (:address)")
				.param("address", FAKE_ADDRESS)
				.update();
		}))
			.isInstanceOf(DataIntegrityViolationException.class)
			.satisfies(exception -> {
				assertThat(exception.getMessage()).contains("error_detail_probe_address_check");
				assertThat(fullText(exception)).doesNotContain(FAKE_ADDRESS).doesNotContain("Failing row");
			});
	}

	private static String fullText(Throwable exception) {
		StringBuilder text = new StringBuilder();
		for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
			text.append(cause).append('\n');
		}
		return text.toString();
	}

}
