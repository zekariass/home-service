package com.homeservice.api.shared.reference;

import java.util.Objects;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/**
 * Allocates new reference codes. Inject the application's instance (backed by
 * {@code SecureRandom}, so codes cannot be guessed from one another); tests may construct one
 * with a seeded generator.
 * <p>
 * {@link #next} draws codes until one is not taken, normally on the first draw. Pass a check
 * against the current market, for example {@code code -> requests.existsByReference(code.value())}
 * on a market-scoped repository. The unique constraint on {@code (market_id, reference)} remains
 * the final guard: if two concurrent transactions draw the same code in the same market (a chance
 * of about one in 34 billion per pair), the second insert fails with a
 * {@code DataIntegrityViolationException} and its transaction rolls back. Nothing retries that
 * automatically; the operation fails and the caller (or the client) may repeat it.
 */
public class ReferenceCodeGenerator {

	/** Draws before giving up; reaching it means the code space is nearly full, not bad luck. */
	static final int MAX_ATTEMPTS = 5;

	private final RandomGenerator random;

	public ReferenceCodeGenerator(RandomGenerator random) {
		this.random = Objects.requireNonNull(random, "random");
	}

	/**
	 * A new code of the given format that {@code isTaken} reports as free.
	 * @throws IllegalStateException if {@value #MAX_ATTEMPTS} codes in a row are taken
	 */
	public ReferenceCode next(ReferenceCodeFormat format, Predicate<ReferenceCode> isTaken) {
		for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
			ReferenceCode code = format.generate(random);
			if (!isTaken.test(code)) {
				return code;
			}
		}
		throw new IllegalStateException(
				"No free " + format.prefix() + " reference code after " + MAX_ATTEMPTS + " attempts");
	}

}
