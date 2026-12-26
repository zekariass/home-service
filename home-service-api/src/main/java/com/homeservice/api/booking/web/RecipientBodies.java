package com.homeservice.api.booking.web;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.homeservice.api.booking.Recipient;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Who receives the service, as the contract writes it. */
final class RecipientBodies {

	static final String PHONE_NUMBER = "^\\+[1-9][0-9]{7,14}$";

	private RecipientBodies() {
	}

	/** Someone else, reached by phone (RecipientContact). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Contact(@NotNull String type,
			@NotNull @Size(min = 1, max = 100) String name, @NotNull @Pattern(regexp = PHONE_NUMBER) String phoneNumber)
			implements CustomerView, AdminView {

		static Contact from(Recipient.Contact contact) {
			return new Contact("CONTACT", contact.name(), contact.phoneNumber());
		}

		Recipient.Contact toRecipient() {
			return new Recipient.Contact(this.name, this.phoneNumber);
		}

		@Override
		public String toString() {
			return "Contact[...]";
		}

	}

	/** The recipient as the customer sees it (CustomerRecipient). */
	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "type",
			visible = true)
	@JsonSubTypes({ @JsonSubTypes.Type(value = Self.class, name = "CUSTOMER"),
			@JsonSubTypes.Type(value = Contact.class, name = "CONTACT") })
	sealed interface CustomerView permits Self, Contact {

		static CustomerView from(Recipient recipient) {
			return switch (recipient) {
				case Recipient.Account account -> new Self("CUSTOMER");
				case Recipient.Contact contact -> Contact.from(contact);
			};
		}

	}

	/** The customer themselves (CustomerRecipientCustomer). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Self(String type) implements CustomerView {

	}

	/** The recipient as staff see it (AdminRecipient). */
	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "type",
			visible = true)
	@JsonSubTypes({ @JsonSubTypes.Type(value = Account.class, name = "CUSTOMER"),
			@JsonSubTypes.Type(value = Contact.class, name = "CONTACT") })
	sealed interface AdminView permits Account, Contact {

		static AdminView from(Recipient recipient) {
			return switch (recipient) {
				case Recipient.Account account -> new Account("CUSTOMER", account.customerId());
				case Recipient.Contact contact -> Contact.from(contact);
			};
		}

		/** The recipient a staff change gives (AdminRequestChanges). */
		static Recipient toRecipient(AdminView view) {
			return switch (view) {
				case Account account -> new Recipient.Account(account.customerId());
				case Contact contact -> contact.toRecipient();
			};
		}

	}

	/** A customer account (RecipientCustomer). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Account(@NotNull String type, @NotNull UUID customerId) implements AdminView {

	}

}
