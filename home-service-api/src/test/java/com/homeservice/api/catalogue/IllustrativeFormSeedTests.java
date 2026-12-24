package com.homeservice.api.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.markets.MarketService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The seed skips a form that another instance published at the same time, but does not hide its
 * own failures as such a race (review nit N-C of P0.21).
 */
class IllustrativeFormSeedTests {

	static final String SERVICE = "test-seed-service";

	static final JsonNode DEFINITION = JsonMapper.builder().build().createObjectNode();

	private final ServiceForms forms = mock(ServiceForms.class);

	private final CatalogueAdministration administration = mock(CatalogueAdministration.class);

	private final IllustrativeFormSeed seed = new IllustrativeFormSeed(mock(MarketService.class), administration,
			forms, new TransactionTemplate(new NoOpTransactionManager()));

	@BeforeEach
	void anActiveServiceWithoutForm() {
		ServiceView service = mock(ServiceView.class);
		given(service.active()).willReturn(true);
		given(administration.getService(SERVICE)).willReturn(service);
	}

	@Test
	void aRefusalWhileAnotherInstancePublishesIsSkipped() {
		given(forms.history(SERVICE)).willReturn(List.of(), List.of(mock(ServiceFormView.class)));
		given(forms.createDraft(eq(SERVICE), any(), anyString(), any()))
			.willThrow(new DataIntegrityViolationException("duplicate draft"));

		assertThatCode(() -> seed.publish("ET", SERVICE, DEFINITION)).doesNotThrowAnyException();
	}

	@Test
	void aConflictWhileAnotherInstancePublishesIsSkipped() {
		given(forms.history(SERVICE)).willReturn(List.of(), List.of(mock(ServiceFormView.class)));
		given(forms.createDraft(eq(SERVICE), any(), anyString(), any()))
			.willThrow(new ConfigVersionConflictException("open draft"));

		assertThatCode(() -> seed.publish("ET", SERVICE, DEFINITION)).doesNotThrowAnyException();
	}

	@Test
	void aRefusalWithNoFormPublishedIsTheSeedsOwnFailureAndIsRethrown() {
		given(forms.history(SERVICE)).willReturn(List.of());
		DataIntegrityViolationException broken = new DataIntegrityViolationException("foreign key");
		given(forms.createDraft(eq(SERVICE), any(), anyString(), any())).willThrow(broken);

		assertThatExceptionOfType(DataIntegrityViolationException.class)
			.isThrownBy(() -> seed.publish("ET", SERVICE, DEFINITION))
			.isSameAs(broken);
	}

	@Test
	void aCheckThatFailsWhileARefusalIsHandledIsKeptWithTheRefusal() {
		IllegalStateException checkFailed = new IllegalStateException("database unavailable");
		given(forms.history(SERVICE)).willReturn(List.of()).willThrow(checkFailed);
		DataIntegrityViolationException broken = new DataIntegrityViolationException("foreign key");
		given(forms.createDraft(eq(SERVICE), any(), anyString(), any())).willThrow(broken);

		assertThatExceptionOfType(DataIntegrityViolationException.class)
			.isThrownBy(() -> seed.publish("ET", SERVICE, DEFINITION))
			.isSameAs(broken)
			.satisfies(thrown -> assertThat(thrown.getSuppressed()).containsExactly(checkFailed));
	}

	/** Runs the template's callbacks without a database. */
	static final class NoOpTransactionManager extends AbstractPlatformTransactionManager {

		private static final long serialVersionUID = 1L;

		@Override
		protected Object doGetTransaction() {
			return new Object();
		}

		@Override
		protected void doBegin(Object transaction, TransactionDefinition definition) {
		}

		@Override
		protected void doCommit(DefaultTransactionStatus status) {
		}

		@Override
		protected void doRollback(DefaultTransactionStatus status) {
		}

	}

}
