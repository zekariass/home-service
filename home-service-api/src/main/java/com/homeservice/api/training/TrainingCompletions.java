package com.homeservice.api.training;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.training.persistence.TrainingCompletionEntity;
import com.homeservice.api.training.persistence.TrainingCompletionRepository;
import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingModuleRepository;

/**
 * Module completions for other modules (training.yaml "MODULE OWNERSHIP"; support.yaml: the
 * enhanced tier's safeguarding module): whether a provider has a COMPLETED completion of a module,
 * and a module's code for the {@code moduleId} that {@link TrainingModuleCompleted} carries. Works
 * in the caller's market scope, and throws {@link MarketScopeRequiredException} without one.
 */
@Service
public class TrainingCompletions {

	private final TrainingCompletionRepository completions;

	private final TrainingModuleRepository modules;

	TrainingCompletions(TrainingCompletionRepository completions, TrainingModuleRepository modules) {
		this.completions = completions;
		this.modules = modules;
	}

	/**
	 * The provider's COMPLETED completion of the module with this code, if any.
	 * @throws MarketScopeRequiredException without a current market
	 */
	@Transactional(readOnly = true)
	public Optional<TrainingCompletionView> findCompleted(UUID providerId, String moduleCode) {
		MarketScope.require();
		return this.modules.findByCode(moduleCode)
			.flatMap(module -> this.completions
				.findByProviderIdAndModuleIdAndStatus(providerId, module.id(), TrainingCompletionStatus.COMPLETED)
				.map(completion -> view(completion, module)));
	}

	/**
	 * The code of a module of the market, for example to match an event's {@code moduleId}.
	 * @throws MarketScopeRequiredException without a current market
	 */
	@Transactional(readOnly = true)
	public Optional<String> moduleCode(UUID moduleId) {
		MarketScope.require();
		return this.modules.findById(moduleId).map(TrainingModuleEntity::getCode);
	}

	private static TrainingCompletionView view(TrainingCompletionEntity completion, TrainingModuleEntity module) {
		return new TrainingCompletionView(completion.id(), completion.getProviderId(), completion.getModuleId(),
				module.getCode(), completion.getStatus(), completion.getCompletedAt(), completion.getAttemptId(),
				completion.getWithdrawnAt(), completion.getSignOffId());
	}

}
