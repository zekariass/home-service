package com.homeservice.api.booking.persistence;

import tools.jackson.databind.json.JsonMapper;

/** The JSON mapper of booking's JSON columns. */
final class BookingJson {

	static final JsonMapper MAPPER = JsonMapper.builder().build();

	private BookingJson() {
	}

}
