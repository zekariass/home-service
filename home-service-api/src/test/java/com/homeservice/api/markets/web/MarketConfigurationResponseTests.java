package com.homeservice.api.markets.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.markets.AddressFieldView;
import com.homeservice.api.markets.AddressInputType;
import com.homeservice.api.markets.CoverageZoneView;
import com.homeservice.api.markets.LegalDocumentType;
import com.homeservice.api.markets.LegalDocumentView;
import com.homeservice.api.markets.LocalizedName;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The mapping of the P0.13 configuration views to their contract response records. */
class MarketConfigurationResponseTests {

	static final UUID ADDIS_ABABA = UUID.fromString("01a2a257-e902-720c-ae6b-21560f08ddbf");

	static final UUID BOLE_ZONE = UUID.fromString("01a2a7ec-220b-7d81-a9ce-c1ff83b759d3");

	@Test
	void coverageIsCoveredExactlyWhenSomeZoneCoversThePoint() {
		CoverageZoneView zone = new CoverageZoneView(BOLE_ZONE, ADDIS_ABABA, "Bole (illustrative)", true,
				List.of(new LocalizedName("am", "ቦሌ (ለማሳያ)", true)));

		assertThat(CoverageResponse.from(List.of(zone))).isEqualTo(new CoverageResponse(true, List.of(
				new CoverageZoneResponse(BOLE_ZONE, ADDIS_ABABA, "Bole (illustrative)", true,
						List.of(new LocalizedNameResponse("am", "ቦሌ (ለማሳያ)"))))));
		assertThat(CoverageResponse.from(List.of())).isEqualTo(new CoverageResponse(false, List.of()));
	}

	@Test
	void anAddressFieldKeepsItsInputTypeAndANullMaximum() {
		AddressFieldView pin = new AddressFieldView("location", AddressInputType.LOCATION, true, null,
				List.of(new LocalizedName("en", "Map pin", false)));

		assertThat(AddressFieldResponse.from(pin)).isEqualTo(new AddressFieldResponse("location", AddressInputType.LOCATION, true, null,
				List.of(new LocalizedNameResponse("en", "Map pin"))));
	}

	@Test
	void aLegalDocumentKeepsItsTypeAndInstant() {
		LegalDocumentView terms = new LegalDocumentView(LegalDocumentType.PRIVACY_NOTICE, 2, "am", "Title (example)",
				"Body (example)", Instant.parse("2027-01-01T00:00:00Z"));

		assertThat(LegalDocumentResponse.from(terms)).isEqualTo(new LegalDocumentResponse(LegalDocumentType.PRIVACY_NOTICE, 2,
				"am", "Title (example)", "Body (example)", Instant.parse("2027-01-01T00:00:00Z")));
	}

	@Test
	void typedFieldsSerialiseAsTheContractSays() {
		LegalDocumentResponse document = LegalDocumentResponse.from(new LegalDocumentView(
				LegalDocumentType.PRIVACY_NOTICE, 2, "am", "Title (example)", "Body (example)",
				Instant.parse("2027-01-01T00:00:00Z")));
		AddressFieldResponse field = AddressFieldResponse.from(new AddressFieldView("sub_city",
				AddressInputType.SUB_CITY, false, null, List.of(new LocalizedName("en", "Sub-city", false))));

		assertThat(json(document)).containsEntry("type", "privacy-notice")
			.containsEntry("effectiveFrom", "2027-01-01T00:00:00Z");
		assertThat(json(field)).containsEntry("inputType", "SUB_CITY");
	}

	@Test
	void aLegalDocumentTypeReadsBackFromItsJsonValue() {
		assertThat(JsonMapper.shared().readValue("\"provider-agreement\"", LegalDocumentType.class))
			.isEqualTo(LegalDocumentType.PROVIDER_AGREEMENT);
	}

	private static Map<String, Object> json(Object response) {
		return JsonMapper.shared().readValue(JsonMapper.shared().writeValueAsString(response),
				new TypeReference<Map<String, Object>>() {
				});
	}

	@Test
	void legalDocumentTypesRoundTripThroughTheirPathValues() {
		for (LegalDocumentType type : LegalDocumentType.values()) {
			assertThat(LegalDocumentType.fromPathValue(type.pathValue())).contains(type);
		}
		assertThat(LegalDocumentType.fromPathValue("TERMS")).isEmpty();
		assertThat(LegalDocumentType.fromPathValue("cookies")).isEmpty();
	}

}
