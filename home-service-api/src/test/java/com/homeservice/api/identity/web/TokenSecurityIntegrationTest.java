package com.homeservice.api.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.PlainHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityApi.Answer;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.identity.config.IdentitySecrets;
import com.homeservice.api.shared.time.TestClock;

/**
 * The access-token checks are the security boundary: each forged or altered token below is
 * refused, while the same token re-signed unaltered with the API's key is accepted, so each test
 * fails if its check is removed.
 */
@IntegrationTest
class TokenSecurityIntegrationTest {

	static final Instant T0 = Instant.parse("2026-12-24T16:00:00Z");

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	IdentitySecrets secrets;

	IdentityApi api;

	IdentityTestData data;

	String customerToken;

	String staffToken;

	@BeforeEach
	void setUp() {
		api = new IdentityApi(port);
		data = IdentityTestData.from(context);
		data.reset();
		clock.fixAt(T0);
		customerToken = signIn().string("accessToken");
		staffToken = data.staffToken(data.staffUser("token-staff", List.of("ET")), T0);
	}

	@AfterEach
	void tearDown() {
		clock.useSystemTime();
		data.reset();
	}

	@Test
	void theUnalteredTokensReSignedWithTheApisKeyAreAccepted() throws Exception {
		assertThat(me(customerToken)).isEqualTo(200);
		assertThat(me(resigned(customerToken, header -> header, claims -> claims))).isEqualTo(200);
		assertThat(meAsStaff(resigned(staffToken, header -> header, claims -> claims))).isEqualTo(200);
	}

	@Test
	void anUnsignedTokenIsRefused() throws Exception {
		JWTClaimsSet claims = SignedJWT.parse(customerToken).getJWTClaimsSet();
		String unsigned = new PlainJWT(new PlainHeader.Builder().type(new JOSEObjectType("at+jwt")).build(), claims)
			.serialize();

		assertThat(me(unsigned)).isEqualTo(401);
	}

	@Test
	void aTokenSignedWithThePublicKeyAsAnHmacSecretIsRefused() throws Exception {
		byte[] der = secrets.publicKey().getEncoded();
		byte[] pem = ("-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder().encodeToString(der)
				+ "\n-----END PUBLIC KEY-----\n").getBytes();
		for (byte[] secret : List.of(der, pem)) {
			String forged = sign(new JWSHeader.Builder(JWSAlgorithm.HS256).type(new JOSEObjectType("at+jwt"))
				.keyID(secrets.keyId()).build(), SignedJWT.parse(customerToken).getJWTClaimsSet(), new MACSigner(secret));

			assertThat(me(forged)).isEqualTo(401);
		}
	}

	@Test
	void aTokenSignedWithAnotherKeyIsRefused() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		RSAPrivateKey other = (RSAPrivateKey) generator.generateKeyPair().getPrivate();
		SignedJWT original = SignedJWT.parse(customerToken);

		assertThat(me(sign(original.getHeader(), original.getJWTClaimsSet(), new RSASSASigner(other)))).isEqualTo(401);
	}

	@Test
	void aTokenOfAnotherTypeIsRefused() throws Exception {
		assertThat(me(resigned(customerToken, header -> new JWSHeader.Builder(header).type(JOSEObjectType.JWT).build(),
				claims -> claims))).isEqualTo(401);
		assertThat(me(resigned(customerToken, header -> new JWSHeader.Builder(header).type(null).build(),
				claims -> claims))).isEqualTo(401);
	}

	@Test
	void aTokenOfAnotherIssuerIsRefused() throws Exception {
		assertThat(me(resigned(customerToken, header -> header,
				claims -> new JWTClaimsSet.Builder(claims).issuer("https://issuer.example.test").build()))).isEqualTo(401);
	}

	@Test
	void theAudienceMustMatchThePrincipalType() throws Exception {
		assertThat(me(resigned(customerToken, header -> header,
				claims -> new JWTClaimsSet.Builder(claims).audience("home-service-admin").build()))).isEqualTo(401);
		assertThat(meAsStaff(resigned(staffToken, header -> header,
				claims -> new JWTClaimsSet.Builder(claims).audience("home-service-app").build()))).isEqualTo(401);
		assertThat(meAsStaff(resigned(customerToken, header -> header,
				claims -> new JWTClaimsSet.Builder(claims).claim("principal_type", "STAFF").audience("home-service-admin")
					.build()))).isEqualTo(401);
	}

	@Test
	void aTokenIsRefusedBeforeItsNotBeforeTimeBeyondASmallSkew() throws Exception {
		assertThat(me(resigned(customerToken, header -> header,
				claims -> new JWTClaimsSet.Builder(claims).notBeforeTime(Date.from(T0.plusSeconds(60))).build())))
			.isEqualTo(401);
		assertThat(me(resigned(customerToken, header -> header,
				claims -> new JWTClaimsSet.Builder(claims).notBeforeTime(Date.from(T0.plusSeconds(10))).build())))
			.isEqualTo(200);
	}

	@Test
	void aTokenWithoutAnExpiryIsRefused() throws Exception {
		assertThat(me(resigned(customerToken, header -> header,
				claims -> new JWTClaimsSet.Builder(claims).expirationTime(null).build()))).isEqualTo(401);
	}

	@Test
	void theSignInOperationsIgnoreAStaleAuthorizationHeader() {
		clock.advance(Duration.ofMinutes(1));
		Answer signedIn = signIn();
		clock.advance(Duration.ofHours(1));

		Answer refreshed = api.post("/api/v1/auth/tokens/refresh",
				Map.of("refreshToken", signedIn.string("refreshToken"), "deviceId", IdentityApi.DEVICE), "ET",
				signedIn.string("accessToken"));
		assertThat(refreshed.status()).isEqualTo(200);
		assertThat(api.post("/api/v1/auth/otp/challenges",
				Map.of("phoneNumber", "+251900000188", "accountType", "CUSTOMER"), "ET", "not-a-token").status())
			.isEqualTo(202);
		assertThat(api.get("/api/v1/auth/me", null, "not-a-token").status()).isEqualTo(401);
	}

	@Test
	void disablingAnAccountEndsItsAccessTokensAtOnce() {
		data.jdbc().update("update user_accounts set status = 'DISABLED'");

		assertThat(me(customerToken)).isEqualTo(401);
	}

	@Test
	void disablingAStaffUserEndsTheirAccessTokensAtOnce() {
		data.jdbc().update("update staff_users set status = 'DISABLED'");

		assertThat(meAsStaff(staffToken)).isEqualTo(401);
	}

	private int me(String token) {
		return api.me(token).status();
	}

	private int meAsStaff(String token) {
		return api.get("/api/v1/auth/me", "ET", token).status();
	}

	private String resigned(String token, UnaryOperator<JWSHeader> header, UnaryOperator<JWTClaimsSet> claims)
			throws ParseException, JOSEException {
		SignedJWT original = SignedJWT.parse(token);
		return sign(header.apply(original.getHeader()), claims.apply(original.getJWTClaimsSet()),
				new RSASSASigner(secrets.privateKey()));
	}

	private static String sign(JWSHeader header, JWTClaimsSet claims, JWSSigner signer) throws JOSEException {
		SignedJWT jwt = new SignedJWT(header, claims);
		jwt.sign(signer);
		return jwt.serialize();
	}

	private Answer signIn() {
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		String code = data.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		Answer signedIn = api.verifyCode(challenge.string("challengeId"), code, IdentityApi.DEVICE);
		assertThat(signedIn.status()).isEqualTo(200);
		return signedIn;
	}

}
