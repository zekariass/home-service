package com.homeservice.api.administration.versionstore;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.modulith.ApplicationModule;
import org.springframework.stereotype.Component;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.UnknownConfigTypeException;

/**
 * Every {@link ConfigType} registered as a Spring bean. It is the only source of a type's
 * approval rule and validator: services resolve the type a caller passes by name, and refuse an
 * instance that is not the registered one, so a caller cannot skip approval or validation by
 * building its own type with a registered name.
 * <p>
 * Start-up fails if two beans have the same name, or if a name's first part is not an
 * application module (a package directly under the application's package whose
 * {@code package-info} is annotated with {@link ApplicationModule}).
 */
@Component
class ConfigTypeRegistry {

	/** The application's base package, whose direct sub-packages are its modules. */
	private static final String BASE_PACKAGE = "com.homeservice.api";

	private final Map<String, ConfigType> types;

	ConfigTypeRegistry(List<ConfigType> types) {
		Map<String, ConfigType> byName = new LinkedHashMap<>();
		for (ConfigType type : types) {
			String module = type.name().substring(0, type.name().indexOf('.'));
			if (!isModule(module)) {
				throw new IllegalStateException("Config type '%s' must start with the name of the module that owns it, "
					.formatted(type.name()) + "but '" + module + "' is not an application module");
			}
			if (byName.putIfAbsent(type.name(), type) != null) {
				throw new IllegalStateException("Two config types are registered with the name '" + type.name() + "'");
			}
		}
		this.types = Collections.unmodifiableMap(byName);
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
			throw new UnknownConfigTypeException("Config type '" + argument.name()
					+ "' differs from the registered bean of that name: pass the owning module's registered constant");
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

}
