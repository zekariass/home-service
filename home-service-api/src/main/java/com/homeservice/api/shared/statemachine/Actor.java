package com.homeservice.api.shared.statemachine;

import java.util.Objects;

/**
 * The actor applying an event: its {@link ActorType type} and an identifier. For customers,
 * providers and staff the identifier is their internal user ID. For {@link ActorType#SYSTEM} it
 * names the job or timer (for example {@code offer-expiry}), and for {@link ActorType#GATEWAY} the
 * external system (for example {@code fake-gateway}).
 * <p>
 * The identifier is recorded in status history and audit entries, so it must never be personal
 * data such as a phone number or a name.
 *
 * @param type the actor type, checked against a transition's allowed actor types
 * @param id the actor's identifier, never blank
 */
public record Actor(ActorType type, String id) {

	public Actor {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(id, "id");
		if (id.isBlank()) {
			throw new IllegalArgumentException("Actor id must not be blank");
		}
	}

	public static Actor customer(String id) {
		return new Actor(ActorType.CUSTOMER, id);
	}

	public static Actor provider(String id) {
		return new Actor(ActorType.PROVIDER, id);
	}

	public static Actor staff(String id) {
		return new Actor(ActorType.STAFF, id);
	}

	public static Actor system(String name) {
		return new Actor(ActorType.SYSTEM, name);
	}

	public static Actor gateway(String name) {
		return new Actor(ActorType.GATEWAY, name);
	}

}
