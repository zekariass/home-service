package com.homeservice.api.pricing;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.homeservice.api.catalogue.ServiceFormView;
import com.homeservice.api.catalogue.forms.DimensionSpec;
import com.homeservice.api.catalogue.forms.Question;
import com.homeservice.api.catalogue.forms.Sensitivity;

/**
 * Whether a price book can price the answers to a form version. Package-private.
 * <ul>
 * <li>Every dimension the book declares is a dimension of the form, of the same kind. A book
 * dimension the form does not give would otherwise be absent from every request, and the charge,
 * discount or surcharge that reads it would silently drop out of the price.</li>
 * <li>Every code a rule tests is one of the dimension's codes.</li>
 * <li>No dimension is set by a question marked {@code sensitive} or {@code child_or_elderly}:
 * snapshots keep their dimensions for good, and the database does not let them be deleted.</li>
 * </ul>
 * This checks the dimensions a form declares, not the values: an unanswered conditional question
 * still prices as absent.
 * <p>
 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/33, Q11): Design §5.5 asks
 * to keep sensitive details as briefly as possible, but does not say whether a sensitive answer
 * may set a price. Until the owner decides (or snapshots get a retention or redaction path), a
 * price book may not read such a dimension. The form itself may still declare it; refusing that
 * when the form is published belongs to the catalogue module.
 */
final class PriceBookFormCheck {

	private static final Set<Sensitivity> NOT_FOR_PRICING = Set.of(Sensitivity.SENSITIVE,
			Sensitivity.CHILD_OR_ELDERLY);

	private PriceBookFormCheck() {
	}

	/** Every way the book does not fit the form version, each starting with where; empty if it fits. */
	static List<String> problems(PriceBook book, ServiceFormView form) {
		Map<String, DimensionSpec> specs = form.form()
			.dimensions()
			.stream()
			.collect(Collectors.toMap(DimensionSpec::key, spec -> spec));
		List<String> problems = new ArrayList<>();
		book.dimensions().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
			DimensionSpec spec = specs.get(entry.getKey());
			if (spec == null) {
				problems.add("/dimensions/" + entry.getKey() + ": form " + form.formVersion() + " has no such dimension");
				return;
			}
			if (spec.kind() != entry.getValue()) {
				problems.add("/dimensions/" + entry.getKey() + ": form " + form.formVersion() + " gives a " + spec.kind()
						+ ", not a " + entry.getValue());
			}
			Sensitivity sensitivity = form.form()
				.question(spec.question())
				.map(Question::sensitivity)
				.orElse(Sensitivity.NORMAL);
			if (NOT_FOR_PRICING.contains(sensitivity)) {
				problems.add("/dimensions/" + entry.getKey() + ": form " + form.formVersion() + " sets it from question '"
						+ spec.question() + "', which is marked " + sensitivity.code()
						+ "; a price may not depend on it");
			}
		});
		for (PriceBook.Rule rule : book.rules()) {
			if (rule instanceof PriceBook.ConditionalRule conditional) {
				for (PriceBook.DimensionTest test : conditional.when().dimensions()) {
					DimensionSpec spec = specs.get(test.dimension());
					Set<String> codes = switch (test) {
						case PriceBook.CodeIn in -> in.codes();
						case PriceBook.CodesInclude includes -> Set.of(includes.code());
						default -> Set.of();
					};
					if (spec == null) {
						continue;
					}
					codes.stream()
						.filter(code -> !spec.codes().contains(code))
						.sorted()
						.forEach(code -> problems.add("rule " + rule.code() + ": dimension '" + test.dimension()
								+ "' of form " + form.formVersion() + " has no code '" + code + "'"));
				}
			}
		}
		return problems;
	}

}
