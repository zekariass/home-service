package com.homeservice.api.markets.web;

import java.util.Optional;
import java.util.UUID;

import com.homeservice.api.markets.MarketGeographyService;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminCityInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminCityUpdateInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminCoverageZoneInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminCoverageZoneUpdateInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminSubCityInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminSubCityUpdateInput;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminCityListResponse;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminCityResponse;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminCoverageZoneListResponse;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminCoverageZoneResponse;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminSubCityListResponse;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminSubCityResponse;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The market's cities, sub-cities and coverage zones in Admin (markets.yaml, CITIES). Staff only;
 * the service checks the permissions and the lock order, this controller the request's shape.
 */
@RestController
class GeographyController {

	private static final String MARKET = "/api/v1/admin/markets/{code}";

	private final MarketGeographyService geography;

	private final MarketSetupCallers callers;

	GeographyController(MarketGeographyService geography, MarketSetupCallers callers) {
		this.geography = geography;
		this.callers = callers;
	}

	// --- cities ---

	@GetMapping(MARKET + "/cities")
	AdminCityListResponse cities(@PathVariable String code) {
		return this.callers.inMarket(code, () -> new AdminCityListResponse(
				this.geography.cities().stream().map(AdminCityResponse::from).toList()));
	}

	@PostMapping(MARKET + "/cities")
	@ResponseStatus(HttpStatus.CREATED)
	AdminCityResponse createCity(@PathVariable String code,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminCityInput body) {
		var call = this.callers.call(idempotencyKey, "POST /api/v1/admin/markets/" + code + "/cities", body);
		MarketGeographyService.CityInput input = body.toInput();
		return this.callers.inMarket(code,
				() -> AdminCityResponse.from(this.geography.city(this.geography.createCity(input, call))));
	}

	@PutMapping(MARKET + "/cities/{cityId}")
	AdminCityResponse updateCity(@PathVariable String code, @PathVariable UUID cityId,
			@Valid @RequestBody AdminCityUpdateInput body) {
		long lockVersion = MarketSetupCallers.lockVersion(body.lockVersion());
		MarketGeographyService.CityInput input = body.toInput();
		return this.callers.inMarket(code, () -> {
			this.geography.updateCity(cityId, lockVersion, input);
			return AdminCityResponse.from(this.geography.city(cityId));
		});
	}

	// --- sub-cities ---

	@GetMapping(MARKET + "/cities/{cityId}/sub-cities")
	AdminSubCityListResponse subCities(@PathVariable String code, @PathVariable UUID cityId) {
		return this.callers.inMarket(code, () -> new AdminSubCityListResponse(
				this.geography.subCities(cityId).stream().map(AdminSubCityResponse::from).toList()));
	}

	@PostMapping(MARKET + "/cities/{cityId}/sub-cities")
	@ResponseStatus(HttpStatus.CREATED)
	AdminSubCityResponse createSubCity(@PathVariable String code, @PathVariable UUID cityId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminSubCityInput body) {
		var call = this.callers.call(idempotencyKey,
				"POST /api/v1/admin/markets/" + code + "/cities/" + cityId + "/sub-cities", body);
		MarketGeographyService.SubCityInput input = body.toInput();
		return this.callers.inMarket(code, () -> AdminSubCityResponse
			.from(this.geography.subCity(cityId, this.geography.createSubCity(cityId, input, call))));
	}

	@PutMapping(MARKET + "/cities/{cityId}/sub-cities/{subCityId}")
	AdminSubCityResponse updateSubCity(@PathVariable String code, @PathVariable UUID cityId,
			@PathVariable UUID subCityId, @Valid @RequestBody AdminSubCityUpdateInput body) {
		long lockVersion = MarketSetupCallers.lockVersion(body.lockVersion());
		MarketGeographyService.SubCityInput input = body.toInput();
		return this.callers.inMarket(code, () -> {
			this.geography.updateSubCity(cityId, subCityId, lockVersion, input);
			return AdminSubCityResponse.from(this.geography.subCity(cityId, subCityId));
		});
	}

	// --- coverage zones ---

	@GetMapping(MARKET + "/coverage-zones")
	AdminCoverageZoneListResponse zones(@PathVariable String code,
			@RequestParam(required = false) @Nullable UUID cityId) {
		return this.callers.inMarket(code, () -> new AdminCoverageZoneListResponse(this.geography
			.zones(Optional.ofNullable(cityId))
			.stream()
			.map(AdminCoverageZoneResponse::from)
			.toList()));
	}

	@PostMapping(MARKET + "/coverage-zones")
	@ResponseStatus(HttpStatus.CREATED)
	AdminCoverageZoneResponse createZone(@PathVariable String code,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminCoverageZoneInput body) {
		var call = this.callers.call(idempotencyKey, "POST /api/v1/admin/markets/" + code + "/coverage-zones", body);
		MarketGeographyService.ZoneInput input = body.toInput();
		return this.callers.inMarket(code, () -> AdminCoverageZoneResponse
			.from(this.geography.zone(this.geography.createZone(body.cityId(), input, call))));
	}

	@PutMapping(MARKET + "/coverage-zones/{zoneId}")
	AdminCoverageZoneResponse updateZone(@PathVariable String code, @PathVariable UUID zoneId,
			@Valid @RequestBody AdminCoverageZoneUpdateInput body) {
		long lockVersion = MarketSetupCallers.lockVersion(body.lockVersion());
		MarketGeographyService.ZoneInput input = body.toInput();
		return this.callers.inMarket(code, () -> {
			this.geography.updateZone(zoneId, lockVersion, input);
			return AdminCoverageZoneResponse.from(this.geography.zone(zoneId));
		});
	}

}
