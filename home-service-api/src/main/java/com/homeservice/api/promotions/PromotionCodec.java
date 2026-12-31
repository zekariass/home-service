package com.homeservice.api.promotions;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.promotions.persistence.PromotionEntity;
import com.homeservice.api.shared.money.Money;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The JSON text columns of a promotion (names, service codes, items, makers), and the hash of its
 * terms the AuditLog records (promotions.yaml AUDIT), so a change of terms is visible without the
 * terms themselves being copied into the log.
 */
final class PromotionCodec {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private PromotionCodec() {
	}

	static String names(List<PromotionName> names) {
		List<Map<String, String>> list = new ArrayList<>();
		for (PromotionName name : names) {
			Map<String, String> entry = new LinkedHashMap<>();
			entry.put("language", name.language());
			entry.put("name", name.name());
			list.add(entry);
		}
		return JSON.writeValueAsString(list);
	}

	static List<PromotionName> names(String json) {
		List<Map<String, String>> list = JSON.readValue(json, new TypeReference<List<Map<String, String>>>() {
		});
		return list.stream().map(entry -> new PromotionName(entry.get("language"), entry.get("name"))).toList();
	}

	static String strings(List<String> values) {
		return JSON.writeValueAsString(values);
	}

	static List<String> strings(@Nullable String json) {
		if (json == null) {
			return List.of();
		}
		return JSON.readValue(json, new TypeReference<List<String>>() {
		});
	}

	static String items(List<DiscountableItem> items) {
		return strings(items.stream().map(Enum::name).toList());
	}

	static List<DiscountableItem> items(@Nullable String json) {
		return strings(json).stream().map(DiscountableItem::valueOf).toList();
	}

	static String ids(List<UUID> ids) {
		return strings(ids.stream().map(UUID::toString).toList());
	}

	static List<UUID> ids(String json) {
		return strings(json).stream().map(UUID::fromString).toList();
	}

	/** SHA-256 of the promotion's terms in a fixed order, hex. */
	static String termsHash(PromotionEntity promotion) {
		StringBuilder terms = new StringBuilder();
		terms.append(promotion.getKind()).append('|').append(promotion.getNames()).append('|')
			.append(promotion.getCode()).append('|').append(promotion.getDiscountType()).append('|')
			.append(plain(promotion.getDiscountPercent())).append('|').append(money(promotion.getMaximumDiscount()))
			.append('|').append(money(promotion.getFixedAmount())).append('|')
			.append(promotion.getEligibilityFirstBooking()).append('|').append(promotion.getEligibilityServiceCodes())
			.append('|').append(promotion.getEligibilityItems()).append('|').append(money(promotion.getMinimumSpend()))
			.append('|').append(promotion.getUsageLimit()).append('|').append(promotion.getUsageLimitPerCustomer())
			.append('|').append(money(promotion.getReferrerReward())).append('|')
			.append(money(promotion.getReferredReward())).append('|').append(promotion.getRewardExpiryDays())
			.append('|').append(promotion.getClaimWindowDays()).append('|').append(promotion.getMaxClaimsPerReferrer())
			.append('|').append(promotion.getValidFrom()).append('|').append(promotion.getValidUntil());
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(terms.toString().getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

	private static @Nullable String plain(java.math.@Nullable BigDecimal value) {
		return (value == null) ? null : value.stripTrailingZeros().toPlainString();
	}

	private static @Nullable String money(@Nullable Money money) {
		return (money == null) ? null : money.currency() + " " + plain(money.amount());
	}

}
