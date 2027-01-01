package com.homeservice.api.markets.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import com.homeservice.api.markets.IdempotentCall;
import com.homeservice.api.markets.MarketSetupException;
import com.homeservice.api.markets.MarketSetupService;
import com.homeservice.api.shared.market.MarketScope;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * What every market set-up controller does first (markets.yaml, AUDIENCES AND PATHS): find the
 * market named by the path, in any status (404 if this cell has none), refuse an X-Market header
 * that names another market (400), and run the call in the market's scope. Also the Idempotency-Key
 * and the request's hash, and the hand-checked limits of the request bodies (400).
 */
@Component
class MarketSetupCallers {

	private static final Pattern MARKET_CODE = Pattern.compile("[A-Z]{2}");

	private final MarketSetupService setup;

	private final JsonMapper json;

	MarketSetupCallers(MarketSetupService setup, JsonMapper json) {
		this.setup = setup;
		this.json = json;
	}

	/** Runs the call in the scope of the market the path names. */
	<T> T inMarket(String code, Supplier<T> call) {
		UUID marketId = marketId(code);
		Optional<UUID> header = MarketScope.current();
		if (header.isPresent() && !header.get().equals(marketId)) {
			throw new BadMarketSetupRequestException();
		}
		return MarketScope.call(marketId, call);
	}

	UUID marketId(String code) {
		if (!MARKET_CODE.matcher(code).matches()) {
			throw MarketSetupException.notFound("No market of this cell has this code.");
		}
		return this.setup.findMarketId(code)
			.orElseThrow(() -> MarketSetupException.notFound("No market of this cell has this code."));
	}

	/** The call's Idempotency-Key and the SHA-256 of its path and body. */
	IdempotentCall call(@Nullable String idempotencyKey, String path, Object body) {
		if (idempotencyKey == null || !IdempotentCall.KEY.matcher(idempotencyKey).matches()) {
			throw new BadMarketSetupRequestException();
		}
		String request = path + "\n" + this.json.writeValueAsString(body);
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(request.getBytes(StandardCharsets.UTF_8));
			return new IdempotentCall(idempotencyKey, HexFormat.of().formatHex(digest));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** A text within the contract's length limits: 400 otherwise. */
	static String text(String value, int maxLength) {
		if (value.isEmpty() || value.length() > maxLength) {
			throw new BadMarketSetupRequestException();
		}
		return value;
	}

	static @Nullable String optionalText(@Nullable String value, int maxLength) {
		return (value == null) ? null : text(value, maxLength);
	}

	static long lockVersion(Long value) {
		if (value < 0) {
			throw new BadMarketSetupRequestException();
		}
		return value;
	}

}
