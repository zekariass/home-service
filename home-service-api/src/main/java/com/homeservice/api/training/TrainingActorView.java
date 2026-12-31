package com.homeservice.api.training;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.Actor;

/**
 * Who did something (training.yaml TrainingActor): {@code staffId} only for STAFF. Providers and
 * the system carry no ID here.
 */
public record TrainingActorView(Type type, @Nullable UUID staffId) {

	public enum Type {

		PROVIDER, STAFF, SYSTEM

	}

	public TrainingActorView {
		Objects.requireNonNull(type, "type");
		if ((type == Type.STAFF) != (staffId != null)) {
			throw new IllegalArgumentException("Only a staff actor has a staff ID");
		}
	}

	static TrainingActorView staff(UUID staffId) {
		return new TrainingActorView(Type.STAFF, staffId);
	}

	/** The staff user's ID of a staff actor. */
	static UUID staffId(Actor actor) {
		if (actor.type() != com.homeservice.api.shared.statemachine.ActorType.STAFF) {
			throw new IllegalArgumentException("Not a staff actor: " + actor.type());
		}
		return UUID.fromString(actor.id());
	}

}
