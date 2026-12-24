package com.homeservice.api.shared.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Native SQL bypasses Hibernate's market scoping. So a native query on a repository of a
 * {@link MarketScopedEntity} must take a {@code UUID marketId} parameter and use it as
 * {@code :marketId} in the SQL, or carry {@link UnscopedQuery} with a reason.
 */
class NativeQueryScopingTests {

	@Test
	void nativeQueriesOnMarketScopedRepositoriesAreScopedOrMarkedUnscoped() {
		List<Class<?>> repositories = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages("com.homeservice.api")
			.stream()
			.filter(JavaClass::isInterface)
			.filter(type -> type.isAssignableTo(Repository.class))
			.<Class<?>>map(JavaClass::reflect)
			.toList();

		assertThat(repositories).isNotEmpty();
		assertThat(violations(repositories)).isEmpty();
	}

	@Test
	void theRuleCatchesAnUnscopedNativeQuery() {
		assertThat(violations(List.of(Fixtures.LeakyRepository.class))).hasSize(3)
			.allSatisfy(violation -> assertThat(violation).contains("LeakyRepository"));
	}

	@Test
	void theRuleAcceptsAScopedOrExplicitlyUnscopedNativeQueryAndIgnoresPlatformData() {
		assertThat(violations(List.of(Fixtures.ScopedRepository.class, Fixtures.PlatformRepository.class))).isEmpty();
	}

	static List<String> violations(Collection<Class<?>> repositories) {
		List<String> violations = new ArrayList<>();
		for (Class<?> repository : repositories) {
			Class<?> domainType = ResolvableType.forClass(repository).as(Repository.class).getGeneric(0).resolve();
			if (domainType == null || !MarketScopedEntity.class.isAssignableFrom(domainType)) {
				continue;
			}
			for (Method method : repository.getMethods()) {
				Query query = AnnotatedElementUtils.findMergedAnnotation(method, Query.class);
				boolean nativeQuery = (query != null && query.nativeQuery()) || method.isAnnotationPresent(NativeQuery.class);
				if (!nativeQuery || method.isAnnotationPresent(UnscopedQuery.class)) {
					continue;
				}
				String sql = (query != null) ? query.value() : method.getAnnotation(NativeQuery.class).value();
				boolean hasMarketParameter = Arrays.stream(method.getParameters())
					.anyMatch(parameter -> parameter.getType() == UUID.class && "marketId".equals(nameOf(parameter)));
				if (!hasMarketParameter || !sql.contains(":marketId")) {
					violations.add(repository.getName() + "." + method.getName()
							+ ": native query without a UUID marketId parameter used as :marketId, and no @UnscopedQuery");
				}
			}
		}
		return violations;
	}

	private static String nameOf(Parameter parameter) {
		Param param = parameter.getAnnotation(Param.class);
		return (param != null) ? param.value() : parameter.getName();
	}

	static final class Fixtures {

		@NoRepositoryBean
		interface LeakyRepository extends Repository<PricedTestItem, UUID> {

			@Query(value = "select * from test_priced_items", nativeQuery = true)
			List<PricedTestItem> everything();

			@NativeQuery("select * from test_priced_items where label = :label")
			List<PricedTestItem> byLabel(String label);

			@NativeQuery("select * from test_priced_items where market_id = :market")
			List<PricedTestItem> wrongParameterName(UUID market);

		}

		@NoRepositoryBean
		interface ScopedRepository extends Repository<PricedTestItem, UUID> {

			@NativeQuery("select * from test_priced_items where market_id = :marketId")
			List<PricedTestItem> inMarket(UUID marketId);

			@NativeQuery("select count(*) from test_priced_items where market_id = :marketId and label = :label")
			long countInMarket(@Param("marketId") UUID market, String label);

			@UnscopedQuery(reason = "fixture: a platform-wide count")
			@NativeQuery("select count(*) from test_priced_items")
			long countEverywhere();

			/** JPQL is scoped by Hibernate and needs no market parameter. */
			@Query("select i from PricedTestItem i where i.label = :label")
			List<PricedTestItem> jpql(String label);

		}

		@NoRepositoryBean
		interface PlatformRepository extends Repository<Object, String> {

			@NativeQuery("select code from currencies")
			List<String> codes();

		}

		private Fixtures() {
		}

	}

}
