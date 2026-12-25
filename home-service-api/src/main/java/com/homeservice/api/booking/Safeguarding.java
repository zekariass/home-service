package com.homeservice.api.booking;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.forms.DimensionSpec;
import com.homeservice.api.catalogue.forms.FormDefinition;
import com.homeservice.api.catalogue.forms.Question;
import com.homeservice.api.catalogue.forms.Sensitivity;
import com.homeservice.api.pricing.PriceSnapshotView;
import com.homeservice.api.shared.market.MarketScope;

import tools.jackson.databind.node.ObjectNode;

/**
 * Who may see the answers about children or elderly people (Design §5.6, §14.4): staff with
 * {@code booking.view-safeguarding-details}. Others see the answers without them, with the
 * questions named in {@code withheldQuestions}, and the price lines of a version priced from such
 * an answer are withheld too, since a line can reveal it (contract AdminAnsweredForm).
 * <p>
 * OPEN-QUESTION (P1.A0-C, Q21, https://github.com/zekariass/home-service/issues/72): the pricing module does not say which line comes from which
 * dimension. Placeholder: every line of such a version is withheld; the total is shown.
 * <p>
 * Staff who may see them and are shown them leave an audit entry (Design §15.5, §14.4).
 */
@Component
class Safeguarding {

	static final String VIEWED_ACTION = "booking.safeguarding-details.viewed";

	private final ServiceForms forms;

	private final AuditLog audit;

	Safeguarding(ServiceForms forms, AuditLog audit) {
		this.forms = forms;
		this.audit = audit;
	}

	/** The questions of a form version about children or elderly people. */
	Set<String> protectedQuestions(String serviceCode, int formNumber) {
		return definition(serviceCode, formNumber).questions().stream()
			.filter(question -> question.sensitivity() == Sensitivity.CHILD_OR_ELDERLY)
			.map(Question::id)
			.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * The questions whose answers decide whether a question about children or elderly people is
	 * shown: those its {@code showIf} names, and theirs in turn. Changing one could hide it (Q18).
	 */
	Set<String> questionsProtectedVisibilityDependsOn(String serviceCode, int formNumber) {
		FormDefinition form = definition(serviceCode, formNumber);
		Set<String> found = new java.util.HashSet<>();
		for (Question question : form.questions()) {
			if (question.sensitivity() != Sensitivity.CHILD_OR_ELDERLY) {
				continue;
			}
			Question current = question;
			while (current.showIf() != null && found.add(current.showIf().question())) {
				current = form.question(current.showIf().question()).orElseThrow();
			}
		}
		return Set.copyOf(found);
	}

	/**
	 * Answers as a reader sees them.
	 * @param withhold whether the reader is staff without the safeguarding permission
	 */
	AnswersView answers(String serviceCode, int formNumber, UUID formVersionId, ObjectNode answers, boolean withhold) {
		if (!withhold) {
			return new AnswersView(formNumber, formVersionId, answers, List.of());
		}
		Set<String> hidden = protectedQuestions(serviceCode, formNumber);
		ObjectNode shown = answers.deepCopy();
		List<String> withheld = hidden.stream().filter(answers::has).sorted().toList();
		withheld.forEach(shown::remove);
		return new AnswersView(formNumber, formVersionId, shown, withheld);
	}

	/** Whether a price snapshot was calculated from an answer about children or elderly people. */
	boolean pricedFromProtectedAnswer(String serviceCode, PriceSnapshotView snapshot) {
		int formNumber = snapshot.formVersion().number();
		Set<String> hidden = protectedQuestions(serviceCode, formNumber);
		if (hidden.isEmpty()) {
			return false;
		}
		Map<String, ?> dimensions = snapshot.dimensions().values();
		return definition(serviceCode, formNumber).dimensions().stream()
			.filter(spec -> hidden.contains(spec.question()))
			.map(DimensionSpec::key)
			.anyMatch(dimensions::containsKey);
	}

	/** Whether any of these answers names a protected question. */
	boolean namesProtected(String serviceCode, int formNumber, Collection<String> questions) {
		Set<String> hidden = protectedQuestions(serviceCode, formNumber);
		return questions.stream().anyMatch(hidden::contains);
	}

	/**
	 * Records that staff with the permission were shown protected answers of a record.
	 * @param shown the protected questions answered in what they were shown; nothing is recorded if
	 * none
	 */
	void recordViewed(StaffAccess staff, String targetType, UUID targetId, Collection<String> shown) {
		if (!staff.safeguarding() || shown.isEmpty()) {
			return;
		}
		this.audit.append(new AuditRecord(staff.actor(), VIEWED_ACTION, targetType, targetId.toString(),
				MarketScope.require(), Map.of("questions", shown.stream().sorted().toList())));
	}

	private FormDefinition definition(String serviceCode, int formNumber) {
		return this.forms.getPublishedForm(serviceCode, formNumber).form();
	}

}
