package com.homeservice.api.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.identity.config.OwnerAccountProperties;
import com.homeservice.api.shared.statemachine.Actor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes a change of the owner account visible (markets.yaml GO-LIVE, AUDIT): at start-up, when the
 * configured owner account differs from the last one recorded, appends
 * {@value #ACTION} to the platform audit chain, with the configured and the previous account and
 * the configuration's source. The account is recorded as a SHA-256 of its identity provider and
 * subject, never the subject itself. Runs in a transaction that holds no market row (LOCK ORDER).
 */
@Component
class OwnerAccountAudit {

	static final String ACTION = "identity.owner-account.configured";

	static final String TARGET_TYPE = "identity.owner-account";

	static final String TARGET_ID = "default";

	static final String NONE = "none";

	private static final Logger log = LoggerFactory.getLogger(OwnerAccountAudit.class);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final OwnerAccountProperties owner;

	private final AuditLog audit;

	private final TransactionTemplate transactions;

	OwnerAccountAudit(OwnerAccountProperties owner, AuditLog audit, TransactionTemplate transactions) {
		this.owner = owner;
		this.audit = audit;
		this.transactions = transactions;
	}

	@EventListener(ApplicationReadyEvent.class)
	void recordIfChanged() {
		this.transactions.executeWithoutResult(status -> {
			String configured = fingerprint(this.owner);
			String previous = lastRecorded();
			if (configured.equals(previous)) {
				return;
			}
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("account", configured);
			details.put("previousAccount", previous);
			details.put("source", "deployment-configuration");
			this.audit.append(new AuditRecord(Actor.system("identity"), ACTION, TARGET_TYPE, TARGET_ID, null, details));
			log.info("Recorded a change of the owner account in the platform audit chain");
		});
	}

	private String lastRecorded() {
		List<AuditEntry> entries = this.audit.entriesFor(null, TARGET_TYPE, TARGET_ID);
		for (int i = entries.size() - 1; i >= 0; i--) {
			AuditEntry entry = entries.get(i);
			if (ACTION.equals(entry.action())) {
				JsonNode account = JSON.readTree(entry.details()).get("account");
				return account == null ? NONE : account.asString();
			}
		}
		return NONE;
	}

	/** The configured owner account as a SHA-256 of its provider and subject, or {@value #NONE}. */
	static String fingerprint(OwnerAccountProperties owner) {
		@Nullable String provider = owner.identityProvider();
		@Nullable String subject = owner.subject();
		if (provider == null || subject == null) {
			return NONE;
		}
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
				.digest((provider + "\n" + subject).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
