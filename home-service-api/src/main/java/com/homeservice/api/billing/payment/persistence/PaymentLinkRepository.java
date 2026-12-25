package com.homeservice.api.billing.payment.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.homeservice.api.shared.persistence.UnscopedQuery;

/** Payment links of the current market (scoped by Hibernate), and the one lookup across markets. */
public interface PaymentLinkRepository extends JpaRepository<PaymentLinkEntity, UUID> {

	/**
	 * The link that has this token hash, in any market, as its ID, market and stored hash (hex): the token names the
	 * market, so a request that carries one has no market yet. The caller then enters that market
	 * and reads the link there.
	 */
	@UnscopedQuery(reason = "A payment-link token is presented without a market: the link it names says which "
			+ "market the request acts in. Returns only the link's ID, market and stored hash; the caller loads "
			+ "the link in that market.")
	@Query(value = """
			SELECT CAST(id AS varchar) || ' ' || CAST(market_id AS varchar) || ' ' || encode(token_hash, 'hex')
			FROM payment_links
			WHERE token_key_id = :tokenKeyId AND token_hash = :tokenHash
			""", nativeQuery = true)
	Optional<String> findIdAndMarketByToken(String tokenKeyId, byte[] tokenHash);

	/** The invoice's links, newest first. */
	List<PaymentLinkEntity> findByInvoiceIdOrderByCreatedAtDescIdDesc(UUID invoiceId);

	/** The link, locked until the transaction ends. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select l from PaymentLinkEntity l where l.id = :id")
	Optional<PaymentLinkEntity> lockById(UUID id);

	/**
	 * Records that the link's checkout was read, without changing its version: opening a link is not
	 * a change staff must reload for before revoking it.
	 */
	@Modifying
	@Query("update PaymentLinkEntity l set l.lastOpenedAt = :at where l.id = :id")
	int recordOpened(UUID id, Instant at);

}
