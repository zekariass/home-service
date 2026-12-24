package com.homeservice.api.billing.payment.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Redacting a webhook payload changes only what the redaction masks: amounts stay exactly as the
 * gateway sent them (S4 of the P0.28 security review).
 */
class WebhookPayloadsTests {

	@Test
	void numbersAreWrittenBackExactly() {
		String payload = """
				{"id":"evt_1","data":{"amount":1250.10,"large":12345678901234567.89,"count":12345678901234567890123,\
				"zero":0.00,"text":"1250.10","payer":{"name":"Test Payer","phone":"+251900000000"}}}""";

		String redacted = WebhookPayloads.redact(payload, event -> WebhookPayloads.maskObject(event, "[x]", "data", "payer"));

		assertThat(redacted).contains("\"amount\":1250.10")
			.contains("\"large\":12345678901234567.89")
			.contains("\"count\":12345678901234567890123")
			.contains("\"zero\":0.00")
			.contains("\"text\":\"1250.10\"")
			.contains("\"payer\":{\"name\":\"[x]\",\"phone\":\"[x]\"}")
			.doesNotContain("Test Payer")
			.doesNotContain("+251900000000");
	}

	@Test
	void aPayloadThatIsNotAJsonObjectKeepsNothing() {
		assertThat(WebhookPayloads.redact("not json", event -> {
		})).isEqualTo(WebhookPayloads.UNREADABLE);
		assertThat(WebhookPayloads.redact("[1, 2]", event -> {
		})).isEqualTo(WebhookPayloads.UNREADABLE);
	}

	@Test
	void aMissingPathMasksNothing() {
		assertThat(WebhookPayloads.redact("{\"id\":\"evt_1\"}", event -> WebhookPayloads.maskObject(event, "[x]",
				"data", "payer")))
			.isEqualTo("{\"id\":\"evt_1\"}");
	}

}
