package com.homeservice.api.billing;

/**
 * The current market has no number series for a document type, so nothing of that type can be
 * issued. A market's series are seeded by migration (Plan decision D6); this is a configuration
 * error, never a client error, and fails closed.
 */
public class InvoiceNumberingNotConfiguredException extends IllegalStateException {

	public InvoiceNumberingNotConfiguredException(String series) {
		super("The current market has no " + series + " number series");
	}

}
