package com.homeservice.api.shared.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.aopalliance.intercept.MethodInvocation;
import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * An application module listener runs in its event's market; a platform event's listener runs
 * without one; and a listener on anything else fails instead of silently running without a market.
 */
class EventMarketScopeAdvisorTests {

	private final EventMarketScopeAdvisor.EnterEventMarket interceptor = new EventMarketScopeAdvisor.EnterEventMarket();

	private final AtomicReference<Optional<UUID>> marketAtListener = new AtomicReference<>();

	@Test
	void marketEventListenerRunsInTheEventsMarket() throws Throwable {
		OutboxTestEvent event = OutboxTestEvent.create();

		Object result = interceptor.invoke(listenerCall(event));

		assertThat(result).isEqualTo("handled");
		assertThat(marketAtListener.get()).contains(event.marketId());
	}

	@Test
	void marketEventListenerCalledInAnotherMarketStillRunsInTheEventsMarket() throws Throwable {
		OutboxTestEvent event = OutboxTestEvent.create();

		MarketScope.call(UuidV7.next(), () -> {
			try {
				return interceptor.invoke(listenerCall(event));
			}
			catch (Throwable failure) {
				throw new AssertionError(failure);
			}
		});

		assertThat(marketAtListener.get()).contains(event.marketId());
	}

	@Test
	void platformEventListenerRunsWithoutAMarket() throws Throwable {
		interceptor.invoke(listenerCall(OutboxPlatformTestEvent.create()));

		assertThat(marketAtListener.get()).isEmpty();
	}

	@Test
	void listenerOnSomethingThatIsNotADomainEventFails() throws Throwable {
		MethodInvocation call = listenerCall("not a domain event");

		assertThatIllegalStateException().isThrownBy(() -> interceptor.invoke(call))
			.withMessageContaining("MarketEvent or PlatformEvent");
		verify(call, never()).proceed();
	}

	@Test
	void listenerFailureIsRethrownUnchanged() throws Throwable {
		MethodInvocation call = mock(MethodInvocation.class);
		IllegalArgumentException failure = new IllegalArgumentException("simulated listener failure");
		when(call.getArguments()).thenReturn(new Object[] { OutboxTestEvent.create() });
		when(call.proceed()).thenThrow(failure);

		assertThat(catchThrowable(() -> interceptor.invoke(call))).isSameAs(failure);
	}

	private MethodInvocation listenerCall(Object argument) throws Throwable {
		MethodInvocation call = mock(MethodInvocation.class);
		when(call.getArguments()).thenReturn(new Object[] { argument });
		when(call.getMethod()).thenReturn(Object.class.getMethod("toString"));
		when(call.proceed()).thenAnswer(invocation -> {
			marketAtListener.set(MarketScope.current());
			return "handled";
		});
		return call;
	}

}
