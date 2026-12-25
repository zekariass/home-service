package com.homeservice.api.provider;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * Who did something to a provider record (provider.yaml ProviderActor): the provider, a staff
 * user (with their ID) or the system.
 * @param type who
 * @param staffId the staff user, only for {@link Type#STAFF}
 */
public record ProviderActor(Type type, @Nullable UUID staffId) {

	public static final ProviderActor PROVIDER = new ProviderActor(Type.PROVIDER, null);

	public static final ProviderActor SYSTEM = new ProviderActor(Type.SYSTEM, null);

	public enum Type {

		PROVIDER, STAFF, SYSTEM

	}

	public ProviderActor {
		Objects.requireNonNull(type, "type");
		if ((type == Type.STAFF) != (staffId != null)) {
			throw new IllegalArgumentException("Only a staff actor has a staff ID");
		}
	}

	public static ProviderActor staff(UUID staffId) {
		return new ProviderActor(Type.STAFF, staffId);
	}

	/**
	 * The actor of a state-machine actor: a staff user's ID is their UUID; providers and the
	 * system carry none.
	 * @throws IllegalArgumentException for customers and gateways, which never act on providers
	 */
	public static ProviderActor of(Actor actor) {
		return switch (actor.type()) {
			case STAFF -> staff(UUID.fromString(actor.id()));
			case PROVIDER -> PROVIDER;
			case SYSTEM -> SYSTEM;
			case CUSTOMER, GATEWAY -> throw new IllegalArgumentException("A " + actor.type() + " never acts on a provider");
		};
	}

	static ActorType actorType(Type type) {
		return ActorType.valueOf(type.name());
	}

}
