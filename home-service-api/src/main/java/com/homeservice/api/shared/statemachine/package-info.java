/**
 * A small, pure state-machine engine (Design §8.5): each status domain is written down as a
 * {@link com.homeservice.api.shared.statemachine.TransitionTable transition table} of rows
 * (from state, event, guard, to state, side effects, allowed actor types), and the code applies
 * exactly that table.
 * <p>
 * The engine only decides. {@link com.homeservice.api.shared.statemachine.TransitionTable#apply
 * apply} either returns a {@link com.homeservice.api.shared.statemachine.TransitionResult} (the
 * target state and the names of the side effects to run) or throws a
 * {@link com.homeservice.api.shared.statemachine.TransitionRejectedException} that says why. It
 * has no persistence and no Spring dependency: storing the new status, recording the status
 * history (the {@code administration} module's {@code StatusHistory}) and running the side
 * effects belong to the calling module, inside its own transaction.
 * <p>
 * Tables are introspectable, so documentation and tests can be generated from them (see
 * {@code TransitionTableTestFactory} in the test sources).
 * <p>
 * Published to every module as the {@code statemachine} named interface of the shared module.
 */
@NullMarked
@NamedInterface("statemachine")
package com.homeservice.api.shared.statemachine;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
