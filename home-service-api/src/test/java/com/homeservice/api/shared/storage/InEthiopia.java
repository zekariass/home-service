package com.homeservice.api.shared.storage;

import java.lang.reflect.Method;
import java.util.UUID;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;

import com.homeservice.api.shared.market.MarketScope;

/**
 * Runs each test method in the Ethiopia market's scope (a seeded market), as a job or request
 * would: {@code FileStorageService} works in its caller's scope and never enters one.
 */
class InEthiopia implements InvocationInterceptor {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	@Override
	public void interceptTestMethod(Invocation<Void> invocation, ReflectiveInvocationContext<Method> invocationContext,
			ExtensionContext extensionContext) throws Throwable {
		Throwable[] failure = new Throwable[1];
		MarketScope.run(ETHIOPIA, () -> {
			try {
				invocation.proceed();
			}
			catch (Throwable ex) {
				failure[0] = ex;
			}
		});
		if (failure[0] != null) {
			throw failure[0];
		}
	}

}
