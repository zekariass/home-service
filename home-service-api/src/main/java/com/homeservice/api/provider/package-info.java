/**
 * <b>Provider</b> module (Design §7, §15.2): provider records, a simplified recruitment pipeline
 * with every stage recorded with who and when, documents with expiry, skills and certification
 * levels, category activations, coverage zones and the home location (P1.B1); the availability
 * calendar (weekly pattern, exceptions, leave) and the provider app's own operations (P1.B1b).
 * <p>
 * <b>Published API</b>, the only types other modules may use: the services
 * {@link com.homeservice.api.provider.ProviderService} (records, lists, search, home location,
 * status changes), {@link com.homeservice.api.provider.ProviderPipelineService} (stage outcomes,
 * skills, category activations), {@link com.homeservice.api.provider.ProviderDocumentService}
 * (documents and their files), {@link com.homeservice.api.provider.ProviderEligibilityService}
 * (eligibility for a service, the market's requirements),
 * {@link com.homeservice.api.provider.ProviderAvailabilityService} (the weekly pattern, exceptions
 * and the calendar), {@link com.homeservice.api.provider.ProviderLeaveService} (leave requests),
 * {@link com.homeservice.api.provider.ProviderSelfService} (the signed-in provider's own record),
 * {@link com.homeservice.api.provider.ProviderAvailabilityQuery} and
 * {@link com.homeservice.api.provider.ProviderDirectory} (backend reads for assignment),
 * {@link com.homeservice.api.provider.ProviderCertifications} (the level training's awards set), their view
 * and input records, enums, exceptions, the transition tables
 * ({@link com.homeservice.api.provider.ProviderLifecycle},
 * {@link com.homeservice.api.provider.StageOutcomeLifecycle},
 * {@link com.homeservice.api.provider.DocumentLifecycle},
 * {@link com.homeservice.api.provider.LeaveLifecycle}) and the events
 * {@link com.homeservice.api.provider.ProviderStatusChanged},
 * {@link com.homeservice.api.provider.ProviderEligibilityChanged},
 * {@link com.homeservice.api.provider.ProviderCategoryDeactivated},
 * {@link com.homeservice.api.provider.ProviderDocumentExpiryWarningDue},
 * {@link com.homeservice.api.provider.ProviderDocumentRejected},
 * {@link com.homeservice.api.provider.ProviderAvailabilityChanged} and
 * {@link com.homeservice.api.provider.ProviderLeaveRequestDecided}, which carry IDs and codes only.
 * <p>
 * <b>Internal</b>: {@code provider.persistence} (entities, repositories, JDBC queries) and
 * {@code provider.web} (the staff and provider-app REST controllers). Records hold personal data (names, phone numbers,
 * coordinates, document numbers): it is never logged, never put in events, and withheld from
 * callers without the permission for it (provider.yaml, "Personal and sensitive data").
 */
@ApplicationModule(displayName = "Provider")
@NullMarked
package com.homeservice.api.provider;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
