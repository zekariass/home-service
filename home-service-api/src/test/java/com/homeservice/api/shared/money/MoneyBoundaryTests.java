package com.homeservice.api.shared.money;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.members;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.money.web.LeakyResponses;

/**
 * Money never crosses the API boundary as {@link Money}: types in {@code ..web..} packages (request
 * and response records, controllers) hold and return {@link MoneyAmount} instead, which carries the
 * amount as a string at the currency's exponent.
 */
class MoneyBoundaryTests {

	static final ArchRule NO_MONEY_IN_WEB_TYPES = members().that()
		.areDeclaredInClassesThat()
		.resideInAPackage("..web..")
		.should(notUseMoneyInTheirType())
		.because("API types carry MoneyAmount, the string form at the currency's exponent (AGENTS.md section 6)");

	@Test
	void productionWebTypesDoNotHoldMoney() {
		JavaClasses production = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages("com.homeservice.api");

		NO_MONEY_IN_WEB_TYPES.check(production);
	}

	@Test
	void theRuleCatchesMoneyInAFieldAListOrAReturnType() {
		assertThatThrownBy(() -> NO_MONEY_IN_WEB_TYPES.check(classes(LeakyResponses.PriceResponse.class)))
			.isInstanceOf(AssertionError.class).hasMessageContaining("PriceResponse.price");
		assertThatThrownBy(() -> NO_MONEY_IN_WEB_TYPES.check(classes(LeakyResponses.PriceListResponse.class)))
			.isInstanceOf(AssertionError.class).hasMessageContaining("PriceListResponse.prices");
		assertThatThrownBy(() -> NO_MONEY_IN_WEB_TYPES.check(classes(LeakyResponses.PriceView.class)))
			.isInstanceOf(AssertionError.class).hasMessageContaining("PriceView.price()");
	}

	@Test
	void moneyAmountIsAllowed() {
		assertThatCode(() -> NO_MONEY_IN_WEB_TYPES.check(classes(LeakyResponses.WellFormedPriceResponse.class)))
			.doesNotThrowAnyException();
	}

	private static JavaClasses classes(Class<?> type) {
		return new ClassFileImporter().importClasses(type);
	}

	private static ArchCondition<JavaMember> notUseMoneyInTheirType() {
		return new ArchCondition<>("not have Money in their type") {

			@Override
			public void check(JavaMember member, ConditionEvents events) {
				JavaType type = switch (member) {
					case JavaField field -> field.getType();
					case JavaMethod method -> method.getReturnType();
					default -> null;
				};
				if (type != null && type.getAllInvolvedRawTypes().stream().anyMatch(raw -> raw.isEquivalentTo(Money.class))) {
					events.add(SimpleConditionEvent.violated(member, member.getFullName() + " uses Money"));
				}
			}

		};
	}

}
