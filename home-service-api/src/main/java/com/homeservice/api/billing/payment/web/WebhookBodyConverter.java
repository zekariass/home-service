package com.homeservice.api.billing.payment.web;

import java.io.IOException;
import java.io.InputStream;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.AbstractHttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotWritableException;

/**
 * Reads a {@link WebhookBody} with a bound: a body whose declared {@code Content-Length} is over the
 * limit is refused before a byte is read, and any other body (chunked, or with a false length) is
 * read up to one byte past the limit and refused if it gets there. Either way the request fails with
 * {@link WebhookTooLargeException} (413). It only reads; webhook bodies are never written.
 */
final class WebhookBodyConverter extends AbstractHttpMessageConverter<WebhookBody> {

	private final int maxBytes;

	WebhookBodyConverter(int maxBytes) {
		super(MediaType.APPLICATION_JSON);
		if (maxBytes < 1) {
			throw new IllegalArgumentException("maxBytes must be positive");
		}
		this.maxBytes = maxBytes;
	}

	@Override
	protected boolean supports(Class<?> type) {
		return WebhookBody.class == type;
	}

	@Override
	protected boolean canWrite(@Nullable MediaType mediaType) {
		return false;
	}

	@Override
	protected WebhookBody readInternal(Class<? extends WebhookBody> type, HttpInputMessage message)
			throws IOException {
		if (message.getHeaders().getContentLength() > this.maxBytes) {
			throw new WebhookTooLargeException();
		}
		try (InputStream body = message.getBody()) {
			byte[] bytes = body.readNBytes(this.maxBytes + 1);
			if (bytes.length > this.maxBytes) {
				throw new WebhookTooLargeException();
			}
			return new WebhookBody(bytes);
		}
	}

	@Override
	protected void writeInternal(WebhookBody body, HttpOutputMessage message) {
		throw new HttpMessageNotWritableException("Webhook bodies are never written");
	}

}
