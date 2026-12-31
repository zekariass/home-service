/**
 * <b>Promotions and referrals</b> module.
 * <p>
 * Promotion codes, referral tracking and service credits (Design §15.2, §6.8, §10.9; contract
 * {@code contracts/openapi/modules/promotions.yaml}). P1.Q1a builds promotion codes: their
 * maker-checker lifecycle, holds at checkout counted atomically against usage limits, and their
 * commit as credit notes when a payment attempt starts, through billing's
 * {@link com.homeservice.api.billing.CheckoutDiscountSource}. Referrals and service credits follow
 * in P1.Q1b.
 * <p>
 * <b>Provider pay is never lowered by a discount</b> (Design §6.8, §10.8): every discount is
 * platform-funded, reaches billing only as a credit note on the customer's invoice, and never
 * reaches the ledger's pay rules, whose {@code PayFacts} have no price or discount input.
 * <p>
 * <b>Decision D13 is not made.</b> Every amount, limit and rule the design leaves open is staff's
 * promotion terms or named market configuration ({@link PromotionsProperties}), marked ILLUSTRATIVE,
 * with an {@code OPEN-QUESTION} naming the contract's question (P1.Q0-C, Q1 to Q21;
 * https://github.com/zekariass/home-service/pull/98).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Promotions and referrals")
@NullMarked
package com.homeservice.api.promotions;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
