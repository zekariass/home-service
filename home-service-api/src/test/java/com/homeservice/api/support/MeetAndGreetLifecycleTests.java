package com.homeservice.api.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.support.MeetAndGreetLifecycle.Context;
import com.homeservice.api.support.MeetAndGreetLifecycle.Event;

/**
 * The meet-and-greet status domain (support.yaml, "Status domains"): every row, the officer's
 * guard (Q6(a)), every disallowed actor and every pair without a row. The service's use of the
 * table is covered by {@code MeetAndGreetIntegrationTest}. Also the in-person rule of Q6(d).
 */
class MeetAndGreetLifecycleTests {

	static final TransitionTableTestFactory.Fixtures<MeetAndGreetStatus, Event, Context> FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public Context passingContext(Transition<MeetAndGreetStatus, Event, Context> row) {
			return new Context(true);
		}

		@Override
		public Optional<Context> failingContext(Transition<MeetAndGreetStatus, Event, Context> row) {
			return Optional.of(new Context(false));
		}

		@Override
		public Context anyContext(MeetAndGreetStatus state, Event event) {
			return new Context(true);
		}

	};

	@TestFactory
	Stream<DynamicNode> meetAndGreetTable() {
		return TransitionTableTestFactory.forTable(MeetAndGreetLifecycle.TABLE, FIXTURES).tests();
	}

	@Test
	void theFirstMeetAndGreetForAPlacementInAListedCategoryIsInPerson() {
		List<String> listed = List.of("childcare");

		assertThat(MeetAndGreetService.inPersonRequired(true, "childcare", false, listed)).isTrue();
		assertThat(MeetAndGreetService.inPersonRequired(true, "childcare", true, listed)).as("after one counted")
			.isFalse();
		assertThat(MeetAndGreetService.inPersonRequired(false, "childcare", false, listed)).as("not a placement")
			.isFalse();
		assertThat(MeetAndGreetService.inPersonRequired(true, "elderly-care", false, listed)).as("not listed")
			.isFalse();
		assertThat(MeetAndGreetService.inPersonRequired(true, "elderly-care", false, null))
			.as("no configuration: fail closed")
			.isTrue();
	}

	@Test
	void theDeciderIsNeverTheRecorderOrTheConductor() {
		UUID recorder = UUID.fromString("01a2b000-0000-7000-8000-0000000d0001");
		UUID conductor = UUID.fromString("01a2b000-0000-7000-8000-0000000d0002");
		UUID officer = UUID.fromString("01a2b000-0000-7000-8000-0000000d0003");

		assertThat(MeetAndGreetService.apart(recorder, conductor, recorder)).isFalse();
		assertThat(MeetAndGreetService.apart(recorder, conductor, conductor)).isFalse();
		assertThat(MeetAndGreetService.apart(recorder, conductor, officer)).isTrue();
	}

}
