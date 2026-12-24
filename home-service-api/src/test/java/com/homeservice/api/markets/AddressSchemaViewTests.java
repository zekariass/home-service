package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.homeservice.api.markets.AddressViolation.Problem;

/** The form checks of an address against a market's schema, with Ethiopia's fields (Design §13.2). */
class AddressSchemaViewTests {

	static final AddressSchemaView ETHIOPIA = new AddressSchemaView(List.of(field("location", AddressInputType.LOCATION, true),
			field("city", AddressInputType.CITY, true), field("sub_city", AddressInputType.SUB_CITY, true),
			text("woreda", true), text("house_number", false), text("landmark", true), text("building", false),
			text("floor", false), text("apartment", false)));

	@Test
	void aCompleteAddressFits() {
		assertThat(ETHIOPIA.validate(validAddress())).isEmpty();
	}

	@Test
	void optionalFieldsMayBeLeftOut() {
		Map<String, String> address = validAddress();
		address.remove("house_number");
		address.put("building", " ");

		assertThat(ETHIOPIA.validate(address)).isEmpty();
	}

	@Test
	void requiredFieldsMustBePresentAndNotBlank() {
		Map<String, String> address = validAddress();
		address.remove("location");
		address.put("landmark", "  ");

		assertThat(ETHIOPIA.validate(address)).containsExactly(new AddressViolation("location", Problem.MISSING),
				new AddressViolation("landmark", Problem.MISSING));
	}

	/** Design §13.2: never require a postcode; Ethiopia's schema does not even have one. */
	@Test
	void aPostcodeIsNotPartOfAnEthiopianAddress() {
		Map<String, String> address = validAddress();
		address.put("postcode", "1000");

		assertThat(ETHIOPIA.field("postcode")).isEmpty();
		assertThat(ETHIOPIA.validate(address)).containsExactly(new AddressViolation("postcode", Problem.UNKNOWN_FIELD));
	}

	@Test
	void valuesMustHaveTheirFieldsForm() {
		Map<String, String> address = validAddress();
		address.put("location", "91.0,38.8");
		address.put("city", "Addis Ababa");
		address.put("landmark", "x".repeat(201));

		assertThat(ETHIOPIA.validate(address)).containsExactly(new AddressViolation("location", Problem.INVALID_VALUE),
				new AddressViolation("city", Problem.INVALID_VALUE), new AddressViolation("landmark", Problem.TOO_LONG));
	}

	@Test
	void lengthIsCountedInCharactersSoEthiopicTextIsNotPenalised() {
		Map<String, String> address = validAddress();
		address.put("landmark", "ከ".repeat(200));

		assertThat(ETHIOPIA.validate(address)).isEmpty();
	}

	@Test
	void fieldKeysAreUnique() {
		assertThatThrownBy(() -> new AddressSchemaView(List.of(text("woreda", true), text("woreda", false))))
			.isInstanceOf(IllegalArgumentException.class);
	}

	static Map<String, String> validAddress() {
		Map<String, String> address = new HashMap<>();
		address.put("location", "8.995,38.8");
		address.put("city", "01a2a257-e902-720c-ae6b-21560f08ddbf");
		address.put("sub_city", "01a2a7ec-2203-7072-8f15-adc36221eb3e");
		address.put("woreda", "Woreda 00 (example)");
		address.put("house_number", "000");
		address.put("landmark", "Behind the example building, blue gate");
		return address;
	}

	static AddressFieldView field(String key, AddressInputType type, boolean required) {
		return new AddressFieldView(key, type, required, null, List.of());
	}

	static AddressFieldView text(String key, boolean required) {
		return new AddressFieldView(key, AddressInputType.TEXT, required, 200, List.of());
	}

}
