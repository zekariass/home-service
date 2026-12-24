package com.homeservice.api.communications.web;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.communications.NotificationPreferenceService;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The signed-in customer's channel preferences (Design §11), in the market the request acts in.
 * <p>
 * Not reachable yet: {@code TemporarySecurityConfiguration} denies every request it does not permit,
 * and it permits none of these, because there is no signed-in customer until identity and access
 * (P0.12). The customer is the authenticated principal's name, read as the customer's ID.
 * <p>
 * Follow-up (P0.12): permit these for signed-in customers, take the customer from P0.12's current
 * user, and the market from the user's permitted market instead of the {@code X-Market} header.
 */
@RestController
@RequestMapping("/api/v1/me/notification-preferences")
class NotificationPreferenceController {

	private final NotificationPreferenceService preferences;

	NotificationPreferenceController(NotificationPreferenceService preferences) {
		this.preferences = preferences;
	}

	@GetMapping
	NotificationPreferencesResponse get(Authentication customer) {
		requireMarket();
		return NotificationPreferencesResponse.from(preferences.get(customerId(customer)));
	}

	@PutMapping
	NotificationPreferencesResponse update(Authentication customer,
			@Valid @RequestBody NotificationPreferencesUpdateRequest request) {
		requireMarket();
		return NotificationPreferencesResponse.from(preferences.update(customerId(customer), request.choices()));
	}

	private static void requireMarket() {
		if (MarketScope.current().isEmpty()) {
			throw new MarketRequiredException();
		}
	}

	private static UUID customerId(Authentication customer) {
		return UUID.fromString(customer.getName());
	}

}
