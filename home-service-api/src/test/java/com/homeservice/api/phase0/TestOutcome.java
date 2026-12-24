package com.homeservice.api.phase0;

import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Whether the test method failed, for an {@code @AfterEach} clean-up that should not wait long
 * after a failure ({@link Phase0Fixtures#deleteCreated(boolean)}). Register it with
 * {@code @RegisterExtension}. JUnit calls it after the test method and before the
 * {@code @AfterEach} methods. A test that did not run (its {@code @BeforeEach} failed) counts as
 * failed.
 */
final class TestOutcome implements AfterTestExecutionCallback {

	private boolean failed = true;

	@Override
	public void afterTestExecution(ExtensionContext context) {
		this.failed = context.getExecutionException().isPresent();
	}

	/** Whether the last test failed or did not run. */
	boolean failed() {
		return this.failed;
	}

}
