package com.homeservice.api.provider;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.provider.DocumentLifecycle.Event;
import com.homeservice.api.provider.persistence.ProviderDocumentRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * The handlers of the document expiry timers. Each runs in the timer's market and transaction,
 * and re-checks the document first: a document that is no longer VERIFIED or SUPERSEDED, or a
 * superseded one no PASSED stage rests on, is left alone.
 */
@Configuration(proxyBeanMethods = false)
class DocumentExpiryHandlers {

	@Bean
	TimerHandler providerDocumentExpiryWarningHandler(ProviderDocumentRepository documents,
			DocumentTransitions transitions, ProviderRecords records) {
		return new TimerHandler() {

			@Override
			public String action() {
				return DocumentExpiryTimers.WARNING_ACTION;
			}

			@Override
			public void handle(com.homeservice.api.shared.timers.Timer timer) {
				documents.findById(timer.target().id())
					.filter(document -> isStillTimed(document, transitions))
					.ifPresent(document -> records.publish(new ProviderDocumentExpiryWarningDue(UuidV7.next(),
							MarketScope.require(), document.getProviderId(), document.id())));
			}

		};
	}

	@Bean
	TimerHandler providerDocumentExpiryHandler(ProviderDocumentRepository documents, DocumentTransitions transitions,
			ProviderRecords records) {
		return new TimerHandler() {

			@Override
			public String action() {
				return DocumentExpiryTimers.EXPIRY_ACTION;
			}

			@Override
			public void handle(com.homeservice.api.shared.timers.Timer timer) {
				documents.findById(timer.target().id())
					.filter(document -> isStillTimed(document, transitions))
					.ifPresent(document -> {
						if (document.getStatus() == ProviderDocumentStatus.VERIFIED) {
							// Its effect publishes ProviderEligibilityChanged.
							transitions.apply(document, Event.EXPIRE, Actor.system(ProviderRecords.SYSTEM_NAME),
									DocumentLifecycle.Context.READY, ProviderRecords.SYSTEM_SOURCE, null);
						}
						else {
							// A superseded document a PASSED stage still rests on: the stage's
							// validUntil has passed, which changes eligibility without a transition.
							records.findOptional(document.getProviderId()).ifPresent(records::publishEligibilityChanged);
						}
					});
			}

		};
	}

	private static boolean isStillTimed(com.homeservice.api.provider.persistence.ProviderDocumentEntity document,
			DocumentTransitions transitions) {
		return document.getStatus() == ProviderDocumentStatus.VERIFIED
				|| (document.getStatus() == ProviderDocumentStatus.SUPERSEDED
						&& transitions.backsAPassedStage(document.id()));
	}

}
