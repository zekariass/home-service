package com.homeservice.api.booking;

/**
 * How a request reached home-service: the customer's own app or website, or an operator recording
 * a call or a WhatsApp or Telegram conversation (Design §6.2, assisted journeys).
 */
public enum RequestSource {

	SELF_SERVICE, PHONE, WHATSAPP, TELEGRAM

}
