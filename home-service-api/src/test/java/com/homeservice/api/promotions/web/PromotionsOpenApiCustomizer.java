package com.homeservice.api.promotions.web;

import java.util.Map;

import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.responses.ApiResponse;

/**
 * Test-only: a promotions handler marked {@link AlsoAnswers} answers those statuses with the body
 * of its declared one, for the API contract check (as booking's customizer; springdoc is a test
 * dependency, so the main code cannot carry its annotations).
 */
@Component
class PromotionsOpenApiCustomizer implements GlobalOperationCustomizer {

	@Override
	public Operation customize(Operation operation, HandlerMethod handlerMethod) {
		AlsoAnswers also = handlerMethod.getMethodAnnotation(AlsoAnswers.class);
		if (also == null || operation.getResponses() == null) {
			return operation;
		}
		ApiResponse declared = operation.getResponses()
			.entrySet()
			.stream()
			.filter(entry -> entry.getKey().startsWith("2"))
			.map(Map.Entry::getValue)
			.findFirst()
			.orElseThrow();
		for (HttpStatus status : also.value()) {
			operation.getResponses().addApiResponse(String.valueOf(status.value()), declared);
		}
		return operation;
	}

}
