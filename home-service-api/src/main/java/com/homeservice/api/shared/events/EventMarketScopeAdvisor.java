package com.homeservice.api.shared.events;

import java.util.UUID;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.core.Ordered;
import org.springframework.modulith.events.ApplicationModuleListener;

import com.homeservice.api.shared.market.MarketScope;

/**
 * Runs every {@link ApplicationModuleListener} in the market of the {@link MarketEvent} it
 * receives. An application module listener runs on another thread, which does not inherit the
 * publisher's market scope, and opens its own transaction. Hibernate fixes a session's market when
 * the transaction starts, so the scope must be entered first: this advisor has the highest
 * precedence and runs before the transaction interceptor (and after {@code @Async} has moved the
 * call to the listener thread).
 * <p>
 * A {@link PlatformEvent} runs without a market. A listener whose argument is neither (not a
 * {@link DomainEvent} at all) fails at once, instead of silently running without a market: its
 * publication is marked failed and shows up in the failed and abandoned gauges.
 */
class EventMarketScopeAdvisor extends DefaultPointcutAdvisor {

	EventMarketScopeAdvisor() {
		super(AnnotationMatchingPointcut.forMethodAnnotation(ApplicationModuleListener.class),
				new EnterEventMarket());
		setOrder(Ordered.HIGHEST_PRECEDENCE);
	}

	static final class EnterEventMarket implements MethodInterceptor {

		@Override
		public @Nullable Object invoke(MethodInvocation invocation) throws Throwable {
			DomainEvent event = eventOf(invocation);
			if (!(event instanceof MarketEvent marketEvent)) {
				return invocation.proceed();
			}
			UUID marketId = marketEvent.marketId();
			if (MarketScope.current().filter(marketId::equals).isPresent()) {
				return invocation.proceed();
			}
			Throwable[] failure = new Throwable[1];
			Object result = MarketScope.call(marketId, () -> {
				try {
					return invocation.proceed();
				}
				catch (Throwable thrown) {
					failure[0] = thrown;
					return null;
				}
			});
			if (failure[0] != null) {
				throw failure[0];
			}
			return result;
		}

		private static DomainEvent eventOf(MethodInvocation invocation) {
			for (Object argument : invocation.getArguments()) {
				if (argument instanceof DomainEvent event) {
					return event;
				}
			}
			throw new IllegalStateException("@ApplicationModuleListener " + invocation.getMethod()
					+ " does not receive a DomainEvent: events between modules implement MarketEvent or PlatformEvent,"
					+ " so the listener knows which market to run in");
		}

	}

}
