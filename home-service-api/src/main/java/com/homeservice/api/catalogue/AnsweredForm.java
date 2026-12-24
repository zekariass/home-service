package com.homeservice.api.catalogue;

import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.catalogue.forms.PricingDimensions;

import tools.jackson.databind.JsonNode;

/**
 * Answers that satisfy one version of a service's form: what a request stores (Design §5.6,
 * §15.7: "form answers + form version"). The answers are only meaningful with their form version,
 * so they travel together; {@link ServiceForms#reanswer} reads that same version again, whatever
 * has been published since.
 *
 * @param serviceCode the service
 * @param formVersion the form version the answers were given to
 * @param formVersionId that version's ID
 * @param answers the normalized answers; may hold personal data, so never log them
 * @param dimensions the pricing dimensions they give, for pricing (P0.23)
 */
public record AnsweredForm(String serviceCode, ConfigVersionRef formVersion, UUID formVersionId, JsonNode answers,
		PricingDimensions dimensions) {

	public AnsweredForm {
		Objects.requireNonNull(serviceCode, "serviceCode");
		Objects.requireNonNull(formVersion, "formVersion");
		Objects.requireNonNull(formVersionId, "formVersionId");
		answers = answers.deepCopy();
		Objects.requireNonNull(dimensions, "dimensions");
	}

	@Override
	public JsonNode answers() {
		return answers.deepCopy();
	}

	@Override
	public String toString() {
		return "AnsweredForm[serviceCode=" + serviceCode + ", formVersion=" + formVersion + ", dimensions="
				+ dimensions.values().keySet() + "]";
	}

}
