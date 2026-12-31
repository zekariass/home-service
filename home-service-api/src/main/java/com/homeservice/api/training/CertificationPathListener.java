package com.homeservice.api.training;

import java.util.List;
import java.util.UUID;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.shared.events.ProcessedEvents;
import com.homeservice.api.training.CertificationPaths.Path;
import com.homeservice.api.training.persistence.CertificationPathRepository;
import com.homeservice.api.training.persistence.ProviderTrainingLocks;
import com.homeservice.api.training.persistence.TrainingCompletionRepository;

/**
 * After a path changes, awards the providers whose completions now meet one of its levels
 * (training.yaml {@code replaceAdminCertificationPath}: "asynchronously"). Runs in the event's market,
 * once per event; it evaluates the skill's path as it is then, for each provider with an open record
 * and a COMPLETED completion of one of its modules.
 * <p>
 * <b>One short transaction per provider</b>, each committed before the next provider's lock is
 * taken: an award appends to the market's AuditLog chain, which a transaction holds until it ends,
 * so one transaction over every provider would hold the chain while it waits for the next
 * provider's lock (a deadlock against that provider's own submission) and would hold up every
 * audited action of the market for the whole run. Evaluation is idempotent per provider (no
 * second award while one is ACTIVE, none again on old evidence), so a run that fails part way is
 * repeated in full when the event is delivered again. Providers are taken in ID order.
 */
@Component
class CertificationPathListener {

	static final String CONSUMER = "training.certification-path-changed";

	private final ProcessedEvents processed;

	private final CertificationPaths paths;

	private final CertificationPathRepository stored;

	private final TrainingCompletionRepository completions;

	private final ProviderDirectory directory;

	private final ProviderTrainingLocks locks;

	private final CertificationAwards awards;

	private final TransactionTemplate eachProvider;

	CertificationPathListener(ProcessedEvents processed, CertificationPaths paths, CertificationPathRepository stored,
			TrainingCompletionRepository completions, ProviderDirectory directory, ProviderTrainingLocks locks,
			CertificationAwards awards, PlatformTransactionManager transactionManager) {
		this.processed = processed;
		this.paths = paths;
		this.stored = stored;
		this.completions = completions;
		this.directory = directory;
		this.locks = locks;
		this.awards = awards;
		this.eachProvider = new TransactionTemplate(transactionManager);
		this.eachProvider.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	@ApplicationModuleListener
	void on(CertificationPathChanged event) {
		this.processed.processOnce(CONSUMER, event, () -> this.paths.skill(event.skillCode()).ifPresent(skill -> {
			Path path = this.paths.path(skill, this.stored.findBySkillCode(skill.code()).orElse(null));
			List<UUID> modules = path.levels().stream().flatMap(level -> level.requiredModuleIds().stream()).toList();
			if (modules.isEmpty()) {
				return;
			}
			List<UUID> candidates = this.completions.findProvidersWithCompletionOf(modules);
			List<UUID> open = this.directory.findByIds(candidates)
				.stream()
				.filter(provider -> provider.status().isOpen())
				.map(ProviderCandidateView::id)
				.sorted()
				.toList();
			for (UUID providerId : open) {
				this.eachProvider.executeWithoutResult(status -> {
					this.locks.lock(providerId);
					this.awards.evaluate(providerId, skill.code());
				});
			}
		}));
	}

}
