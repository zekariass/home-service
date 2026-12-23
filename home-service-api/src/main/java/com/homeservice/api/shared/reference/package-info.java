/**
 * Customer-facing reference codes (Design §15.9), published to every module as the
 * {@code reference} named interface: short codes that can be read out over the phone, unique per
 * market, and separate from internal UUIDs.
 * <p>
 * <b>Format.</b> {@code <PREFIX>-<XXXX>-<XXXX>}, for example {@code RQ-7K3M-9QXC}. The prefix (2 to
 * 4 letters) names the kind of record and is chosen by the owning module. The body is 7 random
 * characters plus 1 check character, in Crockford Base32: digits and upper-case letters without
 * I, L, O and U, so no two characters sound or look alike. 32<sup>7</sup> (about 34 billion)
 * codes per prefix and market. The check character (Luhn mod 32) catches every single mistyped
 * character and almost every swap of two neighbours, so a misheard code is rejected instead of
 * finding someone else's record.
 * <p>
 * <b>Input.</b> {@link com.homeservice.api.shared.reference.ReferenceCodeFormat#parse} accepts
 * what a person types: any case, spaces or hyphens anywhere, the prefix optional, and O, I and L
 * read as 0, 1 and 1.
 * <p>
 * <b>Uniqueness.</b> Store the canonical value in a {@code reference} column with a unique
 * constraint on {@code (market_id, reference)}. Allocate with
 * {@link com.homeservice.api.shared.reference.ReferenceCodeGenerator#next}, which retries when a
 * code is already taken in the current market; the constraint is the final guard against a
 * concurrent insert of the same code.
 * <p>
 * Not for invoice or receipt numbers: their format and numbering (possibly sequential, by law)
 * are open decision D6.
 */
@NamedInterface("reference")
@NullMarked
package com.homeservice.api.shared.reference;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
