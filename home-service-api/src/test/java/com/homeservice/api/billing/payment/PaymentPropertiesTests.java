package com.homeservice.api.billing.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.Profiles;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.util.unit.DataSize;

import com.homeservice.api.billing.PaymentCustomerAction;
import com.homeservice.api.billing.PaymentMethodGroup;
import com.homeservice.api.billing.payment.gateway.PaymentGateway;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGatewayAccess;
import com.homeservice.api.shared.id.UuidV7;

/** Payment configuration is validated, and the fake gateway is refused outside development. */
class PaymentPropertiesTests {

	static final UUID ETHIOPIA = UuidV7.next();

	static final DataSize SIZE = DataSize.ofKilobytes(64);

	static final PaymentProperties.Checkout CHECKOUT = new PaymentProperties.Checkout(Duration.ofMinutes(30), 5, 60,
			Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofHours(24), Duration.ofSeconds(30));

	static final PaymentProperties.Links LINKS = new PaymentProperties.Links(Duration.ofHours(72), 5, 6, 2,
			Duration.ofHours(24), 30, 600, 100, URI.create("https://www.example.test"));

	@Test
	void valuesAreValidatedAndAnEmptyMarketListMeansNoPayments() {
		assertThat(properties(null).markets()).isEmpty();
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties(Duration.ZERO, 10,
				Duration.ofMinutes(5), SIZE, Map.of(), CHECKOUT, LINKS));
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties(Duration.ofHours(1), 0,
				Duration.ofMinutes(5), SIZE, Map.of(), CHECKOUT, LINKS));
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties(Duration.ofHours(1), 10,
				Duration.ofMinutes(5), DataSize.ofBytes(0), Map.of(), CHECKOUT, LINKS));
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties(Duration.ofHours(1), 10,
				Duration.ofMinutes(5), DataSize.ofMegabytes(2), Map.of(), CHECKOUT, LINKS));
		assertThatIllegalArgumentException().isThrownBy(() -> properties(Map.of("et", wallet())));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new PaymentProperties.MarketPayments(Map.of("Fake Wallet", walletMethod())));
	}

	@Test
	void linkAttemptsPerIntentMustLeaveAttemptsForThePayer() {
		// contract billing.yaml, "ATTEMPT BUDGETS": checked when the configuration loads.
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new PaymentProperties(Duration.ofHours(24), 6, Duration.ofMinutes(5), SIZE, Map.of(),
					CHECKOUT, LINKS))
			.withMessageContaining("attempts-per-intent");
		assertThat(new PaymentProperties(Duration.ofHours(24), 7, Duration.ofMinutes(5), SIZE, Map.of(), CHECKOUT,
				LINKS)
			.maxAttemptsPerIntent()).isEqualTo(7);
	}

	@Test
	void aMethodNeedsItsMetadataAndACountdownExactlyForAPromptOnThePhone() {
		assertThat(walletMethod().takes(new BigDecimal("100000.00"))).isTrue();
		assertThat(walletMethod().takes(new BigDecimal("100000.01"))).isFalse();
		// APPROVE_ON_PHONE needs a countdown; REDIRECT has none.
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties.Method(FakePaymentGateway.ID,
				PaymentMethodGroup.MOBILE_MONEY, Map.of("en", "Example"), null, PaymentCustomerAction.APPROVE_ON_PHONE,
				true, null, null, null));
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties.Method(FakePaymentGateway.ID,
				PaymentMethodGroup.CARD, Map.of("en", "Example"), null, PaymentCustomerAction.REDIRECT, false,
				Duration.ofSeconds(180), null, null));
		// Names in at least one language, each with a language tag.
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties.Method(FakePaymentGateway.ID,
				PaymentMethodGroup.CARD, Map.of(), null, PaymentCustomerAction.REDIRECT, false, null, null, null));
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties.Method(FakePaymentGateway.ID,
				PaymentMethodGroup.CARD, Map.of("English", "Example"), null, PaymentCustomerAction.REDIRECT, false,
				null, null, null));
		// The minimum is at most the maximum.
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties.Method(FakePaymentGateway.ID,
				PaymentMethodGroup.CARD, Map.of("en", "Example"), null, PaymentCustomerAction.REDIRECT, false, null,
				new BigDecimal("10"), new BigDecimal("5")));
	}

	@Test
	void theWebsiteBaseUrlIsAnAbsoluteHttpUrlWithoutAQuery() {
		assertThat(links(URI.create("")).websiteBaseUrl()).isNull();
		assertThat(links(URI.create("https://www.example.test")).websiteBaseUrl())
			.isEqualTo(URI.create("https://www.example.test"));
		assertThatIllegalArgumentException().isThrownBy(() -> links(URI.create("/pay")));
		assertThatIllegalArgumentException().isThrownBy(() -> links(URI.create("https://www.example.test/?a=b")));
		assertThatIllegalArgumentException().isThrownBy(() -> links(URI.create("ftp://www.example.test")));
	}

	@Test
	void theRouterSelectsTheConfiguredGatewayPerMarketAndMethod() {
		PaymentGatewayRouter router = router(Map.of("ET", wallet()), "test");

		assertThat(router.route("ET", "fake-wallet")).map(gateway -> gateway.id()).contains(FakePaymentGateway.ID);
		assertThat(router.route("ET", "telebirr")).isEmpty();
		assertThat(router.route("UG", "fake-wallet")).isEmpty();
		assertThat(router.enabledGateway("ET", FakePaymentGateway.ID)).isPresent();
		assertThat(router.enabledGateway("UG", FakePaymentGateway.ID)).isEmpty();
		assertThat(router.marketCode(ETHIOPIA)).contains("ET");
	}

	@Test
	void theFakeGatewayIsRefusedWithoutTheLocalOrTestProfile() {
		assertThat(router(Map.of("ET", wallet()), "local")).isNotNull();
		// The profile decides, not home-service.environment (a promotion target names itself freely).
		assertThat(router(Map.of("ET", wallet()), "test", "promotion-target")).isNotNull();
		assertThatIllegalStateException().isThrownBy(() -> router(Map.of("ET", wallet())));
		assertThatIllegalStateException().isThrownBy(() -> router(Map.of("ET", wallet()), "staging"))
			.withMessageContaining("local development and tests only");
		assertThatIllegalStateException().isThrownBy(() -> router(Map.of("ET", wallet()), "prod"));
		// A development profile next to a deployed one does not enable it either.
		assertThatIllegalStateException().isThrownBy(() -> router(Map.of("ET", wallet()), "test", "prod"));
		assertThatIllegalStateException().isThrownBy(() -> router(Map.of("ET", wallet()), "local", "staging"));
		// No market routing to it: the adapter may exist in any environment.
		assertThat(router(Map.of(), "prod")).isNotNull();
		assertThatIllegalStateException().isThrownBy(() -> router(Map.of("ET", new PaymentProperties.MarketPayments(
				Map.of("example-wallet", method("example-gateway")))), "test"))
			.withMessageContaining("has no adapter");
	}

	@Test
	void inStagingAndProductionThereIsNoFakeAndNothingRoutesToIt() {
		// The fake's beans exist only with local or test (@Profile), so a deployed router gets no
		// adapter, and the base configuration routes no market.
		for (String profile : List.of("staging", "prod")) {
			PaymentGatewayRouter router = new PaymentGatewayRouter(List.of(), properties(Map.of()),
					code -> code.equals("ET") ? Optional.of(ETHIOPIA) : Optional.empty(), environment(profile));
			assertThat(router.route("ET", "fake-wallet")).isEmpty();
			assertThat(router.enabledGateway("ET", FakePaymentGateway.ID)).isEmpty();
			assertThat(router.gateway(FakePaymentGateway.ID)).isEmpty();
			// A deployment that routed a method to the fake would not start.
			assertThatIllegalStateException()
				.isThrownBy(() -> new PaymentGatewayRouter(List.of(), properties(Map.of("ET", wallet())),
						code -> Optional.of(ETHIOPIA), environment(profile)))
				.withMessageContaining("has no adapter");
		}
		assertThat(new StandardEnvironment().acceptsProfiles(
				Profiles.of(FakePaymentGateway.PROFILES))).isFalse();
		assertThat(environment("staging").acceptsProfiles(
				Profiles.of(FakePaymentGateway.PROFILES))).isFalse();
		assertThat(environment("prod").acceptsProfiles(
				Profiles.of(FakePaymentGateway.PROFILES))).isFalse();
		assertThat(environment("test", "prod").acceptsProfiles(
				Profiles.of(FakePaymentGateway.PROFILES))).isFalse();
		assertThat(environment("test").acceptsProfiles(
				Profiles.of(FakePaymentGateway.PROFILES))).isTrue();
	}

	/**
	 * A gateway call that may outlast the request lease would let a retry with the same
	 * Idempotency-Key ask the gateway again while the first call is still running.
	 */
	@Test
	void aGatewayCallMustEndWithinTheRequestLease() {
		for (Duration timeout : List.of(CHECKOUT.requestLease(), CHECKOUT.requestLease().plusSeconds(1))) {
			PaymentGateway slow = (PaymentGateway) java.lang.reflect.Proxy.newProxyInstance(
					PaymentGateway.class.getClassLoader(), new Class<?>[] { PaymentGateway.class },
					(proxy, called, arguments) -> switch (called.getName()) {
						case "id" -> "example-slow";
						case "callTimeout" -> timeout;
						default -> throw new UnsupportedOperationException(called.getName());
					});
			assertThatIllegalStateException()
				.isThrownBy(() -> new PaymentGatewayRouter(List.of(slow), properties(Map.of()),
						code -> Optional.of(ETHIOPIA), environment("test")))
				.withMessageContaining("request-lease");
		}
		assertThat(FakePaymentGatewayAccess.create(Clock.systemUTC()).callTimeout())
			.isLessThan(CHECKOUT.requestLease());
	}

	private static MockEnvironment environment(String... profiles) {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles(profiles);
		return environment;
	}

	private static PaymentProperties.MarketPayments wallet() {
		return new PaymentProperties.MarketPayments(Map.of("fake-wallet", walletMethod()));
	}

	private static PaymentProperties.Method walletMethod() {
		return method(FakePaymentGateway.ID);
	}

	private static PaymentProperties.Method method(String gateway) {
		return new PaymentProperties.Method(gateway, PaymentMethodGroup.MOBILE_MONEY, Map.of("en", "Example wallet"),
				null, PaymentCustomerAction.APPROVE_ON_PHONE, true, Duration.ofSeconds(180), null,
				new BigDecimal("100000.00"));
	}

	private static PaymentProperties.Links links(URI websiteBaseUrl) {
		return new PaymentProperties.Links(Duration.ofHours(72), 5, 6, 2, Duration.ofHours(24), 30, 600, 100, websiteBaseUrl);
	}

	private static PaymentProperties properties(Map<String, PaymentProperties.MarketPayments> markets) {
		return new PaymentProperties(Duration.ofHours(24), 10, Duration.ofMinutes(5), SIZE, markets, CHECKOUT, LINKS);
	}

	private static PaymentGatewayRouter router(Map<String, PaymentProperties.MarketPayments> markets,
			String... profiles) {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles(profiles);
		return new PaymentGatewayRouter(List.of(FakePaymentGatewayAccess.create(Clock.systemUTC())),
				properties(markets), code -> code.equals("ET") ? Optional.of(ETHIOPIA) : Optional.empty(), environment);
	}

}
