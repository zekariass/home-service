package com.homeservice.api.billing;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.billing.persistence.DocumentSeries;
import com.homeservice.api.billing.persistence.NumberSeriesEntity;
import com.homeservice.api.billing.persistence.NumberSeriesRepository;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Gap-free document numbers per market (Design §10.11: "sequential invoice numbers for each
 * market"). A number is taken only inside the transaction that issues the document, with the
 * market's series row locked until that transaction ends: a concurrent issue of the same type
 * waits, and a transaction that rolls back gives its number back with everything else it did. So
 * the committed numbers of a series are 1, 2, 3, ... with no gap and no repeat, at the price of
 * issuing one document of a type per market at a time (an issue's transaction is short).
 * <p>
 * Reference codes ({@code ReferenceCodeGenerator}) are not used: they are random, and invoice
 * numbers must be sequential (AGENTS.md section 6, decision D6).
 */
@Component
class InvoiceNumbering {

	private final NumberSeriesRepository series;

	InvoiceNumbering(NumberSeriesRepository series) {
		this.series = series;
	}

	/**
	 * Takes the next number of the current market's series of {@code type}. Take it as late as
	 * possible in the issuing transaction: the series stays locked until the transaction ends.
	 * @throws InvoiceNumberingNotConfiguredException if the market has no such series
	 * @throws org.springframework.transaction.IllegalTransactionStateException without a transaction
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	NumberSeriesEntity.TakenNumber take(DocumentSeries type) {
		MarketScope.require();
		return this.series.lockSeries(type)
			.orElseThrow(() -> new InvoiceNumberingNotConfiguredException(type.name()))
			.take();
	}

}
