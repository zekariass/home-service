package com.homeservice.api.billing;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The current market has no invoice with the requested ID. The API answers 404. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The market has no invoice with this ID.")
public class InvoiceNotFoundException extends RuntimeException {

	public InvoiceNotFoundException(UUID invoiceId) {
		super("No invoice " + invoiceId + " in the current market");
	}

}
