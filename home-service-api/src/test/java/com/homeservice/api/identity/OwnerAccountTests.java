package com.homeservice.api.identity;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.identity.config.OwnerAccountProperties;
import com.homeservice.api.identity.persistence.StaffUserEntity;
import com.homeservice.api.identity.persistence.StaffUserRepository;
import com.homeservice.api.identity.security.AuthenticatedUserToken;
import com.homeservice.api.shared.statemachine.Actor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

/**
 * The owner account (Plan D16): the one staff identity the deployment configuration names, never a
 * permission, and audited whenever the configuration changes it.
 */
class OwnerAccountTests {

	static final String PROVIDER = "https://idp.example.test";

	static final Instant AT = Instant.parse("2031-03-02T08:00:00Z");

	final StaffUserRepository staffUsers = mock(StaffUserRepository.class);

	@AfterEach
	void signOut() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void theOwnerAccountIsTheActiveStaffUserWithTheConfiguredProviderAndSubject() {
		UUID owner = signedIn(new StaffUserEntity(PROVIDER, "owner-subject"));
		assertThat(access(new OwnerAccountProperties(PROVIDER, "owner-subject")).isOwnerAccount()).isTrue();
		assertThat(access(new OwnerAccountProperties(PROVIDER, "someone-else")).isOwnerAccount()).isFalse();
		assertThat(access(new OwnerAccountProperties("https://other-idp.example.test", "owner-subject")).isOwnerAccount())
			.isFalse();
		assertThat(owner).isNotNull();
	}

	@Test
	void withoutConfigurationThereIsNoOwnerAccount() {
		signedIn(new StaffUserEntity(PROVIDER, "owner-subject"));
		assertThat(access(new OwnerAccountProperties(null, null)).isOwnerAccount()).isFalse();
		assertThat(access(new OwnerAccountProperties(" ", "")).isOwnerAccount()).isFalse();
		assertThatIllegalStateException().isThrownBy(() -> new OwnerAccountProperties(PROVIDER, null));
	}

	@Test
	void aDisabledStaffUserIsNotTheOwnerAccount() {
		StaffUserEntity user = new StaffUserEntity(PROVIDER, "owner-subject");
		user.disable();
		signedIn(user);
		assertThat(access(new OwnerAccountProperties(PROVIDER, "owner-subject")).isOwnerAccount()).isFalse();
	}

	@Test
	void customersAndProvidersAreNeverTheOwnerAccount() {
		UUID id = UUID.randomUUID();
		SecurityContextHolder.getContext().setAuthentication(new AuthenticatedUserToken(new AuthenticatedUser(
				PrincipalType.CUSTOMER, id, UUID.randomUUID(), UUID.randomUUID(), AT, List.of())));
		assertThat(access(new OwnerAccountProperties(PROVIDER, "owner-subject")).isOwnerAccount()).isFalse();
		then(this.staffUsers).should(never()).findById(any());
	}

	@Test
	@SuppressWarnings("unchecked")
	void aChangedOwnerAccountIsAppendedToThePlatformChainAndAnUnchangedOneIsNot() {
		AuditLog audit = mock(AuditLog.class);
		TransactionTemplate transactions = mock(TransactionTemplate.class);
		org.mockito.Mockito.doAnswer(call -> {
			((java.util.function.Consumer<Object>) call.getArgument(0)).accept(null);
			return null;
		}).when(transactions).executeWithoutResult(any());
		OwnerAccountProperties owner = new OwnerAccountProperties(PROVIDER, "owner-subject");
		given(audit.entriesFor(null, OwnerAccountAudit.TARGET_TYPE, OwnerAccountAudit.TARGET_ID)).willReturn(List.of());

		new OwnerAccountAudit(owner, audit, transactions).recordIfChanged();
		ArgumentCaptor<AuditRecord> appended = ArgumentCaptor.forClass(AuditRecord.class);
		then(audit).should().append(appended.capture());
		assertThat(appended.getValue().marketId()).isNull();
		assertThat(appended.getValue().action()).isEqualTo("identity.owner-account.configured");
		assertThat((java.util.Map<String, Object>) appended.getValue().details()).containsEntry("previousAccount", "none")
			.containsEntry("account", OwnerAccountAudit.fingerprint(owner))
			.doesNotContainValue("owner-subject");

		AuditLog recorded = mock(AuditLog.class);
		given(recorded.entriesFor(null, OwnerAccountAudit.TARGET_TYPE, OwnerAccountAudit.TARGET_ID))
			.willReturn(List.of(entry("{\"account\":\"" + OwnerAccountAudit.fingerprint(owner) + "\"}")));
		new OwnerAccountAudit(owner, recorded, transactions).recordIfChanged();
		then(recorded).should(never()).append(any());

		AuditLog changed = mock(AuditLog.class);
		given(changed.entriesFor(null, OwnerAccountAudit.TARGET_TYPE, OwnerAccountAudit.TARGET_ID))
			.willReturn(List.of(entry("{\"account\":\"" + OwnerAccountAudit.fingerprint(owner) + "\"}")));
		new OwnerAccountAudit(new OwnerAccountProperties(null, null), changed, transactions).recordIfChanged();
		ArgumentCaptor<AuditRecord> removed = ArgumentCaptor.forClass(AuditRecord.class);
		then(changed).should().append(removed.capture());
		assertThat((java.util.Map<String, Object>) removed.getValue().details()).containsEntry("account", "none")
			.containsEntry("previousAccount", OwnerAccountAudit.fingerprint(owner));
	}

	private UUID signedIn(StaffUserEntity user) {
		UUID id = UUID.randomUUID();
		given(this.staffUsers.findById(id)).willReturn(Optional.of(user));
		SecurityContextHolder.getContext().setAuthentication(new AuthenticatedUserToken(new AuthenticatedUser(
				PrincipalType.STAFF, id, null, null, AT, List.of("pwd", "mfa"))));
		return id;
	}

	private IdentityStaffAccess access(OwnerAccountProperties owner) {
		return new IdentityStaffAccess(mock(MarketPermissions.class), mock(StepUpVerification.class), this.staffUsers,
				owner, mock(org.springframework.jdbc.core.simple.JdbcClient.class));
	}

	private static AuditEntry entry(String details) {
		return new AuditEntry(UUID.randomUUID(), "platform", 1, null, Actor.system("identity"),
				OwnerAccountAudit.ACTION, OwnerAccountAudit.TARGET_TYPE, OwnerAccountAudit.TARGET_ID, details, null,
				AT.minus(Duration.ofDays(1)), "0", "1");
	}

}
