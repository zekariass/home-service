package com.homeservice.api.billing.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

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

import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGatewayAccess;
import com.homeservice.api.shared.id.UuidV7;

/** Payment configuration is validated, and the fake gateway is refused outside development. */
class PaymentPropertiesTests {

	static final UUID ETHIOPIA = UuidV7.next();

	static final DataSize SIZE = DataSize.ofKilobytes(64);

	@Test
	void valuesAreValidatedAndAnEmptyMarketListMeansNoPayments() {
		assertThat(properties(null).markets()).isEmpty();
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties(Duration.ZERO, 1,
				Duration.ofMinutes(5), SIZE, Map.of()));
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties(Duration.ofHours(1), 0,
				Duration.ofMinutes(5), SIZE, Map.of()));
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties(Duration.ofHours(1), 1,
				Duration.ofMinutes(5), DataSize.ofBytes(0), Map.of()));
		assertThatIllegalArgumentException().isThrownBy(() -> new PaymentProperties(Duration.ofHours(1), 1,
				Duration.ofMinutes(5), DataSize.ofMegabytes(2), Map.of()));
		assertThatIllegalArgumentException().isThrownBy(() -> properties(Map.of("et",
				new PaymentProperties.MarketPayments(Map.of("fake-wallet", "fake")))));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new PaymentProperties.MarketPayments(Map.of("Fake Wallet", "fake")));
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
		assertThatIllegalStateException().isThrownBy(
				() -> router(Map.of("ET", new PaymentProperties.MarketPayments(Map.of("telebirr", "chapa"))), "test"))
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

	private static MockEnvironment environment(String... profiles) {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles(profiles);
		return environment;
	}

	private static PaymentProperties.MarketPayments wallet() {
		return new PaymentProperties.MarketPayments(Map.of("fake-wallet", FakePaymentGateway.ID));
	}

	private static PaymentProperties properties(Map<String, PaymentProperties.MarketPayments> markets) {
		return new PaymentProperties(Duration.ofHours(24), 10, Duration.ofMinutes(5), SIZE, markets);
	}

	private static PaymentGatewayRouter router(Map<String, PaymentProperties.MarketPayments> markets,
			String... profiles) {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles(profiles);
		return new PaymentGatewayRouter(List.of(FakePaymentGatewayAccess.create(Clock.systemUTC())),
				properties(markets), code -> code.equals("ET") ? Optional.of(ETHIOPIA) : Optional.empty(), environment);
	}

}
