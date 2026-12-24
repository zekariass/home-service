package com.homeservice.api.administration.versionstore;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.core.type.MethodMetadata;
import org.springframework.modulith.ApplicationModule;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.UnknownConfigTypeException;

/**
 * Every {@link ConfigType} registered as a Spring bean. It is the only source of a type's
 * approval rule and validator: services resolve the type a caller passes by name, and refuse an
 * instance that is not the registered one, so a caller cannot skip approval or validation by
 * building its own type with a registered name.
 * <p>
 * Start-up fails if:
 * <ul>
 * <li>two beans have the same name;</li>
 * <li>a name's first part is not an application module (a package directly under the
 * application's package whose {@code package-info} is annotated with {@link ApplicationModule});
 * or</li>
 * <li>the {@code @Bean} method that registers a type is not declared in that module's package
 * (or a sub-package), so one module cannot register a type in another module's name. A type bean
 * registered some other way, without a factory method to tell where it came from, is refused
 * too.</li>
 * </ul>
 * What this does not stop: a module passing another module's registered type constant to
 * {@code ConfigVersions}, if that constant is public. Java cannot prevent that. A module that
 * keeps its constants out of its published API has the module boundary test
 * ({@code ModularityTests}) fail the build on such a use; either way, the audit log records who
 * acted.
 */
class ConfigTypeRegistry {

	/** The application's base package, whose direct sub-packages are its modules. */
	private static final String BASE_PACKAGE = "com.homeservice.api";

	/**
	 * A registered type and the class that declares the {@code @Bean} method registering it, or
	 * {@code null} if that is unknown.
	 */
	record Registration(ConfigType type, @Nullable String declaringClass) {

		Registration {
			Objects.requireNonNull(type, "type");
		}

	}

	private final Map<String, ConfigType> types;

	ConfigTypeRegistry(List<Registration> registrations) {
		Map<String, ConfigType> byName = new LinkedHashMap<>();
		for (Registration registration : registrations) {
			ConfigType type = registration.type();
			String module = type.name().substring(0, type.name().indexOf('.'));
			if (!isModule(module)) {
				throw new IllegalStateException(("Config type '%s' must start with the name of the module that owns "
						+ "it, but '%s' is not an application module").formatted(type.name(), module));
			}
			String declaringClass = registration.declaringClass();
			if (declaringClass == null || !declaringClass.startsWith(BASE_PACKAGE + "." + module + ".")) {
				throw new IllegalStateException(("Config type '%s' must be registered by an @Bean method of the %s "
						+ "module (package %s), not by %s").formatted(type.name(), module, BASE_PACKAGE + "." + module,
								(declaringClass != null) ? declaringClass : "a bean without a known factory method"));
			}
			if (byName.putIfAbsent(type.name(), type) != null) {
				throw new IllegalStateException("Two config types are registered with the name '" + type.name() + "'");
			}
		}
		this.types = Collections.unmodifiableMap(byName);
	}

	/** The registry of every {@link ConfigType} bean in the bean factory. */
	static ConfigTypeRegistry of(ConfigurableListableBeanFactory beanFactory) {
		List<Registration> registrations = new ArrayList<>();
		for (String beanName : beanFactory.getBeanNamesForType(ConfigType.class)) {
			registrations.add(new Registration(beanFactory.getBean(beanName, ConfigType.class),
					declaringClass(beanFactory, beanName)));
		}
		return new ConfigTypeRegistry(registrations);
	}

	/**
	 * The registered type with the argument's name.
	 * @throws UnknownConfigTypeException if no type of that name is registered, or the argument
	 * is a different instance from the registered one
	 */
	ConfigType resolve(ConfigType argument) {
		Objects.requireNonNull(argument, "type");
		ConfigType registered = this.types.get(argument.name());
		if (registered == null) {
			throw new UnknownConfigTypeException("Config type '" + argument.name()
					+ "' is not registered: declare it as a Spring bean in the module that owns it");
		}
		if (!registered.equals(argument)) {
			throw new UnknownConfigTypeException("Config type '" + argument.name() + "' differs from the registered "
					+ "bean of that name: pass the owning module's registered constant");
		}
		return registered;
	}

	static boolean isModule(String name) {
		try {
			Class<?> packageInfo = Class.forName(BASE_PACKAGE + "." + name + ".package-info", false,
					ConfigTypeRegistry.class.getClassLoader());
			return packageInfo.isAnnotationPresent(ApplicationModule.class);
		}
		catch (ClassNotFoundException ex) {
			return false;
		}
	}

	/** The class declaring the bean's factory method, or {@code null} if it has none. */
	private static @Nullable String declaringClass(ConfigurableListableBeanFactory beanFactory, String beanName) {
		if (!beanFactory.containsBeanDefinition(beanName)) {
			return null;
		}
		BeanDefinition definition = beanFactory.getBeanDefinition(beanName);
		if (definition instanceof AnnotatedBeanDefinition annotated) {
			MethodMetadata factoryMethod = annotated.getFactoryMethodMetadata();
			if (factoryMethod != null) {
				return factoryMethod.getDeclaringClassName();
			}
		}
		if (beanFactory.getMergedBeanDefinition(beanName) instanceof RootBeanDefinition root) {
			Method factoryMethod = root.getResolvedFactoryMethod();
			if (factoryMethod != null) {
				return factoryMethod.getDeclaringClass().getName();
			}
		}
		return null;
	}

}
