package com.homeservice.api.shared.statemachine;

import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;

/**
 * The tests generated from the sample door table: how a module tests its own transition table.
 */
class SampleDoorTransitionTests {

	@TestFactory
	Stream<DynamicNode> doorTransitions() {
		return TransitionTableTestFactory.forTable(SampleDoor.TABLE, SampleDoor.FIXTURES).tests();
	}

}
