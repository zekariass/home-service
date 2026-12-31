package com.homeservice.api.promotions;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * No such discount on the invoice, or it was already released (404, promotions.yaml
 * removeMyInvoiceDiscount).
 */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class InvoiceDiscountNotFoundException extends RuntimeException {

	public InvoiceDiscountNotFoundException(UUID discountId) {
		super("No discount " + discountId + " held or applied on the invoice");
	}

}
