package com.homeservice.api.booking;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.catalogue.ServiceFormNotFoundException;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.forms.DimensionSpec;
import com.homeservice.api.catalogue.forms.FormDefinition;
import com.homeservice.api.catalogue.forms.Question;
import com.homeservice.api.catalogue.forms.Sensitivity;
import com.homeservice.api.pricing.PriceSnapshotView;
import com.homeservice.api.shared.access.AccessLogUnavailableException;
import com.homeservice.api.shared.access.SensitiveDetailsAccess;
import com.homeservice.api.shared.access.SensitiveDetailsAccessLog;

import tools.jackson.databind.node.ObjectNode;

/**
 * Who may see the answers about children or elderly people (Design §5.6, §14.4): staff with
 * {@code booking.view-safeguarding-details}. Others see the answers without them, with the
 * questions named in {@code withheldQuestions} (with the questions shown only through such an
 * answer, see {@link #withheldQuestions}), and the price lines of a version priced from such an
 * answer are withheld too, since a line can reveal it (contract AdminAnsweredForm).
 * <p>
 * OPEN-QUESTION (P1.A0-C, Q21, https://github.com/zekariass/home-service/issues/72): the pricing module does not say which line comes from which
 * dimension. Placeholder: every line of such a version is withheld; the total is shown.
 * <p>
 * Staff who may see them and are shown them leave an entry in the access log of sensitive household
 * details (Design §12.2, §15.5, §14.4; support.yaml, ACCESS LOG), which the support module keeps.
 */
@Component
class Safeguarding {

	/** The permission that shows the answers (booking.yaml AdminAnsweredForm). */
	static final String PERMISSION = "booking.view-safeguarding-details";

	/** The access log's section for form answers, and its purposes (support.yaml Q11). */
	static final String SECTION = "form-answers";

	static final String REQUEST_PURPOSE = "request-review";

	static final String OFFER_PURPOSE = "offer-preparation";

	private final ServiceForms forms;

	private final SensitiveDetailsAccessLog accessLog;

	Safeguarding(ServiceForms forms, SensitiveDetailsAccessLog accessLog) {
		this.forms = forms;
		this.accessLog = accessLog;
	}

	/** The questions of a form version about children or elderly people. */
	Set<String> protectedQuestions(String serviceCode, int formNumber) {
		return protectedQuestions(definition(serviceCode, formNumber));
	}

	/**
	 * The questions withheld from staff without the permission: those about children or elderly
	 * people, and every question shown only through one of their answers ({@code showIf} reaching
	 * such a question, directly or through other conditions), since whether it is shown, and its
	 * answer, reveal the protected answer. Decided from the definition alone.
	 * <p>
	 * OPEN-QUESTION (P1.A0-C, Q18, https://github.com/zekariass/home-service/issues/72): the
	 * contract withholds only the protected answers themselves. Placeholder (fail closed, owner
	 * decision pending): their dependent questions are withheld too, and listed in
	 * {@code withheldQuestions}.
	 */
	Set<String> withheldQuestions(String serviceCode, int formNumber) {
		return withheldQuestions(definition(serviceCode, formNumber));
	}

	/**
	 * Refuses a staff change of answers that would touch safeguarding answers without
	 * {@code booking.view-safeguarding-details} (contract FormAnswersChange, Q18): one that names a
	 * withheld question ({@link #withheldQuestions}) or a question a protected question's
	 * visibility depends on, or moves the answers to another form version while either version has
	 * a protected question. Decided from the form definitions alone, never from the answers, so a
	 * refusal tells nothing about whether an answer exists, and every refusal is the same.
	 * <p>
	 * OPEN-QUESTION (P1.A0-C, Q18, https://github.com/zekariass/home-service/issues/72): (a)
	 * recording a safeguarding answer without the permission is refused; (b) the contract refuses a
	 * change that would hide such a question through its {@code showIf}. Placeholder for (b): every
	 * change of a question its visibility depends on is refused, even one that would keep it shown,
	 * since telling the two apart needs the answers.
	 * @param current the form version the answers were given to, if any
	 * @throws SafeguardingAccessDeniedException if the change is refused
	 */
	void requireMayChange(StaffAccess staff, String serviceCode, @Nullable Integer current, AnswersChange change) {
		if (staff.safeguarding()) {
			return;
		}
		boolean moving = current != null && current != change.formVersion();
		FormDefinition target;
		try {
			if (moving && !protectedQuestions(serviceCode, current).isEmpty()) {
				throw new SafeguardingAccessDeniedException();
			}
			target = definition(serviceCode, change.formVersion());
		}
		catch (ServiceFormNotFoundException ex) {
			// An unknown form version has no such question; the change is refused with 422.
			return;
		}
		if (moving && !protectedQuestions(target).isEmpty()) {
			throw new SafeguardingAccessDeniedException();
		}
		Set<String> guarded = new HashSet<>(withheldQuestions(target));
		guarded.addAll(upstreamOfProtected(target));
		if (change.named().stream().anyMatch(guarded::contains)) {
			throw new SafeguardingAccessDeniedException();
		}
	}

	/**
	 * Whether a change names a question its form version does not have. A staff change is refused
	 * then, before anything is applied, so the stored answers never hold more keys than the form
	 * has questions (whose count check would otherwise tell whether a withheld question is
	 * answered).
	 */
	boolean namesUnknown(String serviceCode, int formNumber, Collection<String> named) {
		FormDefinition form = definition(serviceCode, formNumber);
		return named.stream().anyMatch(id -> form.question(id).isEmpty());
	}

	/**
	 * Answers as a reader sees them. For staff without the permission, every withheld question of
	 * the form version is listed in {@code withheldQuestions}, answered or not (contract
	 * AdminAnsweredForm), so the list says nothing about the answers.
	 * @param withhold whether the reader is staff without the safeguarding permission
	 */
	AnswersView answers(String serviceCode, int formNumber, UUID formVersionId, ObjectNode answers, boolean withhold) {
		if (!withhold) {
			return new AnswersView(formNumber, formVersionId, answers, List.of());
		}
		List<String> withheld = withheldQuestions(serviceCode, formNumber).stream().sorted().toList();
		ObjectNode shown = answers.deepCopy();
		withheld.forEach(shown::remove);
		return new AnswersView(formNumber, formVersionId, shown, withheld);
	}

	/** Whether a price snapshot was calculated from a withheld answer ({@link #withheldQuestions}). */
	boolean pricedFromProtectedAnswer(String serviceCode, PriceSnapshotView snapshot) {
		int formNumber = snapshot.formVersion().number();
		Set<String> hidden = withheldQuestions(serviceCode, formNumber);
		if (hidden.isEmpty()) {
			return false;
		}
		Map<String, ?> dimensions = snapshot.dimensions().values();
		return definition(serviceCode, formNumber).dimensions().stream()
			.filter(spec -> hidden.contains(spec.question()))
			.map(DimensionSpec::key)
			.anyMatch(dimensions::containsKey);
	}

	/** The withheld questions answered in these answers, which staff with the permission are shown. */
	List<String> answeredWithheld(String serviceCode, int formNumber, ObjectNode answers) {
		return withheldQuestions(serviceCode, formNumber).stream().filter(answers::has).sorted().toList();
	}

	private static Set<String> protectedQuestions(FormDefinition form) {
		return form.questions().stream()
			.filter(question -> question.sensitivity() == Sensitivity.CHILD_OR_ELDERLY)
			.map(Question::id)
			.collect(Collectors.toUnmodifiableSet());
	}

	/** The protected questions and those whose {@code showIf} chain reaches one. */
	private static Set<String> withheldQuestions(FormDefinition form) {
		Set<String> protectedIds = protectedQuestions(form);
		Set<String> withheld = new HashSet<>(protectedIds);
		for (Question question : form.questions()) {
			Question current = question;
			Set<String> seen = new HashSet<>();
			while (current.showIf() != null && seen.add(current.id())) {
				String parent = current.showIf().question();
				if (protectedIds.contains(parent)) {
					withheld.add(question.id());
					break;
				}
				current = form.question(parent).orElseThrow();
			}
		}
		return Set.copyOf(withheld);
	}

	/** The questions a protected question's {@code showIf} names, and theirs in turn. */
	private static Set<String> upstreamOfProtected(FormDefinition form) {
		Set<String> found = new HashSet<>();
		for (String id : protectedQuestions(form)) {
			Question current = form.question(id).orElseThrow();
			while (current.showIf() != null && found.add(current.showIf().question())) {
				current = form.question(current.showIf().question()).orElseThrow();
			}
		}
		return Set.copyOf(found);
	}

	/**
	 * Records that staff with the permission were shown protected answers of a record, in the access
	 * log of sensitive household details (support.yaml, ACCESS LOG; section {@code form-answers}), in
	 * the caller's read-write transaction and before the answers leave the server. If it cannot be
	 * recorded, {@link AccessLogUnavailableException} (503) and nothing is shown.
	 * @param customerId the request's customer, the household (support.yaml Q5)
	 * @param shown the protected questions answered in what they were shown; nothing is recorded if
	 * none
	 */
	void recordViewed(StaffAccess staff, String targetType, UUID targetId, UUID customerId, Collection<String> shown) {
		if (!staff.safeguarding() || shown.isEmpty()) {
			return;
		}
		String purpose = targetType.equals(BookingRecords.OFFER) ? OFFER_PURPOSE : REQUEST_PURPOSE;
		this.accessLog.record(SensitiveDetailsAccess.byStaff(staff.staffId(), PERMISSION, customerId, targetType,
				targetId, List.of(SECTION), purpose, targetType + ".staff-view"));
	}

	private FormDefinition definition(String serviceCode, int formNumber) {
		return this.forms.getPublishedForm(serviceCode, formNumber).form();
	}

}
