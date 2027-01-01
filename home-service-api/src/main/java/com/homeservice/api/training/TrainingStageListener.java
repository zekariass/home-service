package com.homeservice.api.training;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderCertifications;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.shared.events.ProcessedEvents;
import com.homeservice.api.training.CertificationPaths.Path;
import com.homeservice.api.training.persistence.CertificationAwardEntity;
import com.homeservice.api.training.persistence.CertificationAwardRepository;

/**
 * Ticks the TRAINING stage of a provider's onboarding once their training is complete (training.yaml
 * "MODULE OWNERSHIP", TRAINING stage; Q8, decided by the owner on 2026-12-31: "automatic once the
 * required modules and sign-offs are complete"). After each award, once per event, in the event's
 * market: when the provider holds an ACTIVE award for every skill on their record whose
 * certification path awards a level, and for at least one such skill, the provider module records
 * TRAINING as PASSED ({@link ProviderCertifications#passTrainingStage}), which it does only while
 * the stage is not recorded yet. An award rests on COMPLETED modules, and a completion on the
 * passed quiz and the COMPETENT sign-off each module needs, so nothing is ticked without them.
 * <p>
 * OPEN-QUESTION (Q8, https://github.com/zekariass/home-service/pull/94): which modules are "the
 * required modules" is not defined (Design §7.3 step 8: "training completion and assessment").
 * Placeholder, from configuration: those of the lowest level the path of each skill on the
 * provider's record awards (any award of the skill includes them, levels being cumulative, Q5). A
 * provider whose skills have no such path is never ticked automatically; staff record the stage.
 * <p>
 * Reads only in this module; the provider module locks its record, then appends to the AuditLog,
 * in the listener's transaction.
 */
@Component
class TrainingStageListener {

	static final String CONSUMER = "training.training-stage";

	private final ProcessedEvents processed;

	private final CertificationPaths paths;

	private final CertificationAwardRepository awards;

	private final ProviderDirectory directory;

	private final ProviderCertifications certifications;

	TrainingStageListener(ProcessedEvents processed, CertificationPaths paths, CertificationAwardRepository awards,
			ProviderDirectory directory, ProviderCertifications certifications) {
		this.processed = processed;
		this.paths = paths;
		this.awards = awards;
		this.directory = directory;
		this.certifications = certifications;
	}

	@ApplicationModuleListener
	void on(CertificationAwarded event) {
		this.processed.processOnce(CONSUMER, event, () -> {
			if (trainingComplete(event.providerId())) {
				this.certifications.passTrainingStage(event.providerId(), event.awardId());
			}
		});
	}

	/**
	 * Whether every skill on the provider's record whose path awards a level has an ACTIVE award,
	 * and at least one skill does.
	 */
	boolean trainingComplete(UUID providerId) {
		List<String> held = this.directory.find(providerId)
			.map(ProviderCandidateView::skills)
			.orElse(List.of())
			.stream()
			.map(ProviderCandidateView.Skill::skillCode)
			.toList();
		Set<String> trained = this.paths.all()
			.stream()
			.filter(Path::awardsAnything)
			.map(path -> path.skill().code())
			.filter(held::contains)
			.collect(Collectors.toSet());
		if (trained.isEmpty()) {
			return false;
		}
		Set<String> awarded = this.awards.findByProviderIdOrderByAwardedAtDescIdDesc(providerId)
			.stream()
			.filter(award -> award.getStatus() == CertificationAwardStatus.ACTIVE)
			.map(CertificationAwardEntity::getSkillCode)
			.collect(Collectors.toSet());
		return awarded.containsAll(trained);
	}

}
