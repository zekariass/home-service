package com.homeservice.api.catalogue;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.catalogue.forms.FormDefinition;

/**
 * The catalogue's versioned configuration types (P0.20), registered as beans of this module.
 * The constants stay package-private: other modules read forms through {@link ServiceForms}.
 */
@Configuration(proxyBeanMethods = false)
class CatalogueConfigTypes {

	/**
	 * The customer form of a service (Design §5.5, §5.6): key = the service code, content = a form
	 * definition in format 1 ({@code contracts/forms/form-definition.schema.json}), checked by
	 * {@link FormDefinition#problems}. Publishing needs no maker-checker approval: Design §9.2 asks
	 * for it on pricing changes, and a form cannot change a price by itself, since prices are
	 * computed from dimensions by pricing rules that are approved on their own (P0.23).
	 * OPEN-QUESTION (P0.21, https://github.com/zekariass/home-service/pull/29, "form approval"):
	 * a form change can still change which dimensions an answer sets, so the owner may want
	 * maker-checker approval for forms too; that is one
	 * {@code .publishApproval(PublishApproval.REQUIRED)} line here.
	 */
	static final ConfigType FORM = ConfigType.builder("catalogue.form", 1)
		.validator(content -> FormDefinition.problems(content.tree()))
		.build();

	@Bean
	ConfigType catalogueFormConfigType() {
		return FORM;
	}

}
