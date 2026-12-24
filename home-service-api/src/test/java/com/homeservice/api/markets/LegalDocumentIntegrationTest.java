package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.markets.persistence.LegalDocumentEntity;
import com.homeservice.api.markets.persistence.LegalDocumentRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Legal documents by version and language (Design §13.1): the current version is the highest one
 * in effect, by the injected clock, and is never replaced by an older version or another language.
 * The texts are obviously example texts; real ones are published after legal review.
 */
@IntegrationTest
class LegalDocumentIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final Instant JANUARY_2027 = Instant.parse("2027-01-01T00:00:00Z");

	static final Instant JUNE_2027 = Instant.parse("2027-06-01T00:00:00Z");

	static final Instant JANUARY_2028 = Instant.parse("2028-01-01T00:00:00Z");

	@LocalServerPort
	int port;

	@Autowired
	LegalDocumentService documents;

	@Autowired
	LegalDocumentRepository repository;

	@Autowired
	TestClock clock;

	@Autowired
	JdbcClient jdbc;

	@AfterEach
	void restore() {
		clock.useSystemTime();
		jdbc.sql("delete from legal_documents").update();
	}

	@Test
	void theCurrentVersionIsTheHighestInEffect() {
		publishTerms();
		clock.fixAt(Instant.parse("2027-07-01T00:00:00Z"));

		LegalDocumentView current = MarketScope.call(ETHIOPIA, () -> documents.findCurrent(LegalDocumentType.TERMS, "en"))
			.orElseThrow();

		assertThat(current).isEqualTo(new LegalDocumentView(LegalDocumentType.TERMS, 2, "en", "Terms v2 (example)",
				"Example text only.", JUNE_2027));
	}

	@Test
	void aVersionNotYetInEffectIsNotCurrent() {
		publishTerms();
		clock.fixAt(Instant.parse("2027-03-01T00:00:00Z"));

		assertThat(MarketScope.call(ETHIOPIA, () -> documents.findCurrent(LegalDocumentType.TERMS, "en")))
			.map(LegalDocumentView::documentVersion)
			.contains(1);

		clock.fixAt(JANUARY_2028);
		assertThat(MarketScope.call(ETHIOPIA, () -> documents.findCurrent(LegalDocumentType.TERMS, "am")))
			.map(LegalDocumentView::documentVersion)
			.contains(3);
	}

	/** Version 2 has no Amharic text: Amharic readers get nothing rather than the outdated version 1. */
	@Test
	void aMissingTranslationOfTheCurrentVersionIsNotReplacedByAnOlderOne() {
		publishTerms();
		clock.fixAt(Instant.parse("2027-07-01T00:00:00Z"));

		assertThat(MarketScope.call(ETHIOPIA, () -> documents.findCurrent(LegalDocumentType.TERMS, "am"))).isEmpty();
	}

	@Test
	void documentsBelongToTheirMarketAndType() {
		publishTerms();
		clock.fixAt(JANUARY_2028);

		assertThat(MarketScope.call(UGANDA, () -> documents.findCurrent(LegalDocumentType.TERMS, "en"))).isEmpty();
		assertThat(MarketScope.call(ETHIOPIA, () -> documents.findCurrent(LegalDocumentType.PRIVACY_NOTICE, "en"))).isEmpty();
	}

	@Test
	void theCurrentVersionIsServedOverHttpAsTheContractSays() {
		publishTerms();
		clock.fixAt(Instant.parse("2027-07-01T00:00:00Z"));

		Response ok = get("/api/v1/markets/ET/legal-documents/terms?language=en");
		Response missingTranslation = get("/api/v1/markets/ET/legal-documents/terms?language=am");

		assertThat(ok.status()).isEqualTo(200);
		assertThat(ok.body()).isEqualTo(Map.of("type", "terms", "version", 2, "language", "en", "title",
				"Terms v2 (example)", "body", "Example text only.", "effectiveFrom", "2027-06-01T00:00:00Z"));
		OpenApiContract contract = OpenApiContract.load();
		assertThat(contract.violations(ok.body(), contract
			.response("GET", "/api/v1/markets/{code}/legal-documents/{type}", 200)
			.schema("application/json"))).isEmpty();
		assertThat(missingTranslation.status()).isEqualTo(404);
	}

	private void publishTerms() {
		MarketScope.run(ETHIOPIA, () -> repository.saveAll(List.of(
				new LegalDocumentEntity(LegalDocumentType.TERMS, 1, "en", "Terms v1 (example)", "Example text only.",
						JANUARY_2027),
				new LegalDocumentEntity(LegalDocumentType.TERMS, 1, "am", "Terms v1 (example, am)", "Example text only.",
						JANUARY_2027),
				new LegalDocumentEntity(LegalDocumentType.TERMS, 2, "en", "Terms v2 (example)", "Example text only.",
						JUNE_2027),
				new LegalDocumentEntity(LegalDocumentType.TERMS, 3, "en", "Terms v3 (example)", "Example text only.",
						JANUARY_2028),
				new LegalDocumentEntity(LegalDocumentType.TERMS, 3, "am", "Terms v3 (example, am)", "Example text only.",
						JANUARY_2028))));
	}

	private Response get(String path) {
		return RestClient.create("http://localhost:" + port)
			.get()
			.uri(path)
			.exchange((request, response) -> new Response(response.getStatusCode().value(), JsonMapper.shared()
				.readValue(new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8), new TypeReference<>() {
				})));
	}

	record Response(int status, Map<String, Object> body) {
	}

}
