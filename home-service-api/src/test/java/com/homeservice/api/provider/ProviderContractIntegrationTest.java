package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.BOLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * The provider endpoints answer exactly as {@code contracts/openapi/modules/provider.yaml} says:
 * the documented status, media type and headers, and a body that matches the documented schema
 * (no missing and no undocumented fields), for staff with and without the permissions. Every
 * documented example of an implemented operation matches its schema too. All names, numbers and
 * places are fake.
 */
@IntegrationTest
class ProviderContractIntegrationTest {

	static final String PROVIDERS = "/api/v1/admin/providers";

	static final String PROVIDER = PROVIDERS + "/{providerId}";

	static final String DOCUMENTS = "/api/v1/admin/provider-documents";

	static final String DOCUMENT = DOCUMENTS + "/{documentId}";

	static final String AVAILABILITY = PROVIDER + "/availability";

	static final String LEAVE_QUEUE = "/api/v1/admin/provider-leave-requests";

	static final String LEAVE_DECISION = LEAVE_QUEUE + "/{leaveRequestId}";

	static final String MY = "/api/v1/provider";

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	static final String[] ALL_PERMISSIONS = { "provider.view-providers", "provider.manage-providers",
			"provider.manage-pipeline", "provider.view-identity-documents", "provider.view-vetting-details",
			"provider.manage-vetting", "provider.view-home-location" };

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	Environment environment;

	@Autowired
	TestClock clock;

	private final OpenApiContract contract = OpenApiContract.load();

	ProviderFixtures fixtures;

	IdentityTestData identity;

	IdentityApi api;

	String admin;

	String viewer;

	String other;

	@BeforeEach
	void setUp() {
		// Presigned upload URLs are signed with the clock, and the store checks them against its own.
		this.clock.useSystemTime();
		this.fixtures = new ProviderFixtures(this.context);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		Instant now = this.clock.instant();
		this.admin = this.identity.staffToken(this.identity.staffUser("provider-admin", List.of("ET"), ALL_PERMISSIONS),
				now);
		this.viewer = this.identity
			.staffToken(this.identity.staffUser("provider-viewer", List.of("ET"), "provider.view-providers"), now);
		this.other = this.identity
			.staffToken(this.identity.staffUser("provider-other", List.of("ET"), "billing.view-invoices"), now);
		this.api = new IdentityApi(this.port);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	void readsMatchTheContract() {
		UUID active = this.fixtures.activeCleaner(today().plusYears(2)).id();
		UUID applicant = UUID.fromString(createApplicant().string("id"));
		String unknown = UuidV7.next().toString();

		call(HttpMethod.GET, PROVIDERS, PROVIDERS, null, this.admin, 200);
		call(HttpMethod.GET, PROVIDERS, PROVIDERS + "?status=ACTIVE&limit=1", null, this.viewer, 200);
		call(HttpMethod.GET, PROVIDERS, PROVIDERS + "?limit=0", null, this.admin, 400);
		call(HttpMethod.GET, PROVIDERS, PROVIDERS + "?stage=POLICE_CLEARANCE", null, this.viewer, 403);
		call(HttpMethod.GET, PROVIDERS, PROVIDERS, null, null, 401);
		call(HttpMethod.GET, PROVIDERS, PROVIDERS, null, this.other, 403);
		call(HttpMethod.GET, PROVIDERS, PROVIDERS, null, null, this.admin, 400);
		call(HttpMethod.GET, PROVIDERS, PROVIDERS, null, "UG", this.admin, 403);

		Map<String, Object> full = call(HttpMethod.GET, PROVIDER, PROVIDERS + "/" + active, null, this.admin, 200).json();
		assertThat(full).doesNotContainKey("withheld");
		Map<String, Object> limited = call(HttpMethod.GET, PROVIDER, PROVIDERS + "/" + active, null, this.viewer, 200)
			.json();
		assertThat((List<?>) limited.get("withheld")).isNotEmpty();
		call(HttpMethod.GET, PROVIDER, PROVIDERS + "/" + unknown, null, this.admin, 404);
		call(HttpMethod.GET, PROVIDER, PROVIDERS + "/not-a-uuid", null, this.admin, 400);
		call(HttpMethod.GET, PROVIDER, PROVIDERS + "/" + active, null, this.other, 403);

		String homeLocation = PROVIDER + "/home-location";
		IdentityApi.Answer location = call(HttpMethod.GET, homeLocation, PROVIDERS + "/" + applicant + "/home-location",
				null, this.admin, 200);
		assertThat(location.headers().getCacheControl()).isEqualTo("no-store");
		// Every read of a home location is in the market's AuditLog, as the reader's access.
		assertThat(this.fixtures.jdbc
			.sql("select count(*) from audit_log where action = 'provider.home-location.read' and target_id = :id")
			.param("id", applicant.toString())
			.query(Long.class)
			.single()).isEqualTo(1L);
		call(HttpMethod.GET, homeLocation, PROVIDERS + "/" + applicant + "/home-location", null, this.viewer, 403);
		call(HttpMethod.GET, homeLocation, PROVIDERS + "/" + active + "/home-location", null, this.admin, 404);

		String eligibility = PROVIDER + "/eligibility";
		Map<String, Object> eligible = call(HttpMethod.GET, eligibility,
				PROVIDERS + "/" + active + "/eligibility?serviceCode=house-cleaning", null, this.viewer, 200)
			.json();
		assertThat(eligible.get("eligible")).isEqualTo(true);
		call(HttpMethod.GET, eligibility, PROVIDERS + "/" + applicant + "/eligibility?serviceCode=house-cleaning", null,
				this.admin, 200);
		call(HttpMethod.GET, eligibility, PROVIDERS + "/" + active + "/eligibility?serviceCode=no-such-service", null,
				this.admin, 422);
		call(HttpMethod.GET, eligibility, PROVIDERS + "/" + active + "/eligibility", null, this.admin, 400);
		call(HttpMethod.GET, eligibility, PROVIDERS + "/" + unknown + "/eligibility?serviceCode=house-cleaning", null,
				this.admin, 404);

		call(HttpMethod.GET, "/api/v1/admin/provider-requirements", "/api/v1/admin/provider-requirements", null,
				this.viewer, 200);
		call(HttpMethod.GET, "/api/v1/admin/provider-requirements", "/api/v1/admin/provider-requirements", null,
				this.other, 403);

		String search = PROVIDERS + "/search";
		call(HttpMethod.POST, search, search, Map.of("name", "Test Provider"), this.viewer, 200);
		call(HttpMethod.POST, search, search, Map.of("phoneNumber", "+251900779999"), this.admin, 200);
		call(HttpMethod.POST, search, search, Map.of(), this.admin, 400);
		call(HttpMethod.POST, search, search, Map.of("name", "Test Provider"), this.other, 403);

		String documents = PROVIDER + "/documents";
		call(HttpMethod.GET, documents, PROVIDERS + "/" + active + "/documents", null, this.admin, 200);
		call(HttpMethod.GET, documents, PROVIDERS + "/" + active + "/documents", null, this.viewer, 200);
		call(HttpMethod.GET, documents, PROVIDERS + "/" + unknown + "/documents", null, this.admin, 404);
		call(HttpMethod.GET, DOCUMENTS, DOCUMENTS, null, this.admin, 200);
		call(HttpMethod.GET, DOCUMENTS, DOCUMENTS + "?status=VERIFIED&expiresBefore=" + today().plusYears(3), null,
				this.admin, 200);
		call(HttpMethod.GET, DOCUMENTS, DOCUMENTS + "?status=NOT_A_STATUS", null, this.admin, 400);
		call(HttpMethod.GET, DOCUMENTS, DOCUMENTS, null, this.other, 403);
		UUID document = this.fixtures.jdbc
			.sql("select id from provider_documents where provider_id = :id")
			.param("id", active)
			.query(UUID.class)
			.single();
		call(HttpMethod.GET, DOCUMENT, DOCUMENTS + "/" + document, null, this.admin, 200);
		Map<String, Object> withheldNumber = call(HttpMethod.GET, DOCUMENT, DOCUMENTS + "/" + document, null,
				this.viewer, 200).json();
		assertThat(withheldNumber).doesNotContainKey("documentNumber");
		call(HttpMethod.GET, DOCUMENT, DOCUMENTS + "/" + unknown, null, this.admin, 404);
	}

	@Test
	void aProviderOfAnotherMarketIsNotFound() {
		UUID applicant = UUID.fromString(createApplicant().string("id"));
		UUID document = this.fixtures.document(ProviderDocumentKind.IDENTITY_DOCUMENT, applicant, null).id();
		String bothMarkets = this.identity.staffToken(
				this.identity.staffUser("provider-both-markets", List.of("ET", "UG"), ALL_PERMISSIONS),
				this.clock.instant());
		String path = PROVIDERS + "/" + applicant;

		call(HttpMethod.GET, PROVIDER, path, null, "ET", bothMarkets, 200);
		call(HttpMethod.GET, PROVIDER, path, null, "UG", bothMarkets, 404);
		call(HttpMethod.GET, PROVIDER + "/documents", path + "/documents", null, "UG", bothMarkets, 404);
		call(HttpMethod.GET, PROVIDER + "/eligibility", path + "/eligibility?serviceCode=house-cleaning", null, "UG",
				bothMarkets, 404);
		call(HttpMethod.GET, DOCUMENT, DOCUMENTS + "/" + document, null, "UG", bothMarkets, 404);
		call(HttpMethod.GET, DOCUMENT, DOCUMENTS + "/" + document, null, "ET", bothMarkets, 200);
	}

	@Test
	void recordChangesMatchTheContract() {
		IdentityApi.Answer created = createApplicant();
		String id = created.string("id");
		String path = PROVIDERS + "/" + id;

		Map<String, Object> duplicate = applicantInput(created.string("phoneNumber"));
		call(HttpMethod.POST, PROVIDERS, PROVIDERS, duplicate, this.admin, 409);
		Map<String, Object> unknownZone = applicantInput(ProviderFixtures.fakePhoneNumber());
		unknownZone.put("preferredZoneIds", List.of(UuidV7.next().toString()));
		call(HttpMethod.POST, PROVIDERS, PROVIDERS, unknownZone, this.admin, 422);
		call(HttpMethod.POST, PROVIDERS, PROVIDERS, Map.of("fullName", "Test Provider Charlie"), this.admin, 400);
		call(HttpMethod.POST, PROVIDERS, PROVIDERS, applicantInput(ProviderFixtures.fakePhoneNumber()), this.viewer,
				403);

		call(HttpMethod.PATCH, PROVIDER, path, Map.of("lockVersion", version(id), "firstName", "Delta"), this.admin,
				200);
		// A field left out is unchanged: the home location is still there.
		call(HttpMethod.GET, PROVIDER + "/home-location", path + "/home-location", null, this.admin, 200);
		call(HttpMethod.PATCH, PROVIDER, path, Map.of("lockVersion", 0, "firstName", "Echo"), this.admin, 409);
		call(HttpMethod.PATCH, PROVIDER, path, Map.of("firstName", "Echo"), this.admin, 400);
		call(HttpMethod.PATCH, PROVIDER, path,
				Map.of("lockVersion", version(id), "appliedCategoryCodes", List.of("no-such-category")), this.admin, 422);

		String stages = PROVIDER + "/stage-outcomes";
		call(HttpMethod.POST, stages, path + "/stage-outcomes",
				Map.of("lockVersion", version(id), "stage", "SCREENING_CALL", "outcome", "PASSED"), this.admin, 200);
		call(HttpMethod.POST, stages, path + "/stage-outcomes",
				Map.of("lockVersion", version(id), "stage", "IDENTITY_AND_DOCUMENT_VERIFICATION", "outcome", "PASSED",
						"documentId", UuidV7.next().toString()),
				this.admin, 422);
		call(HttpMethod.POST, stages, path + "/stage-outcomes",
				Map.of("lockVersion", version(id), "stage", "APPLICATION", "outcome", "PASSED"), this.admin, 400);
		call(HttpMethod.POST, stages, path + "/stage-outcomes",
				Map.of("lockVersion", version(id), "stage", "POLICE_CLEARANCE", "outcome", "FAILED", "note", "Test note"),
				this.viewer, 403);

		String skills = PROVIDER + "/skills";
		call(HttpMethod.PUT, skills, path + "/skills", Map.of("lockVersion", version(id), "skills",
				List.of(Map.of("code", "cleaner", "certificationLevel", "level-1"))), this.admin, 200);
		call(HttpMethod.PUT, skills, path + "/skills",
				Map.of("lockVersion", version(id), "skills", List.of(Map.of("code", "no-such-skill"))), this.admin, 422);

		String activations = PROVIDER + "/category-activations";
		call(HttpMethod.POST, activations, path + "/category-activations",
				Map.of("lockVersion", version(id), "categoryCodes", List.of("cleaning")), this.admin, 422);
		call(HttpMethod.POST, activations, path + "/category-activations",
				Map.of("lockVersion", version(id), "categoryCodes", List.of()), this.admin, 400);

		call(HttpMethod.POST, PROVIDER + "/suspension", path + "/suspension",
				Map.of("lockVersion", version(id), "reason", "Test reason"), this.admin, 409);
		Map<String, Object> closed = call(HttpMethod.POST, PROVIDER + "/application-closure",
				path + "/application-closure", Map.of("lockVersion", version(id), "reason", "Test reason"), this.admin,
				200)
			.json();
		assertThat(closed.get("status")).isEqualTo("APPLICATION_CLOSED");
		call(HttpMethod.POST, PROVIDER + "/application-closure", PROVIDERS + "/" + UuidV7.next() + "/application-closure",
				Map.of("lockVersion", 0, "reason", "Test reason"), this.admin, 404);
	}

	@Test
	void statusChangesMatchTheContract() {
		UUID ready = this.fixtures.applicant().id();
		this.fixtures.readyForCleaning(ready, today().plusYears(2));
		Map<String, Object> activated = call(HttpMethod.POST, PROVIDER + "/category-activations",
				PROVIDERS + "/" + ready + "/category-activations",
				Map.of("lockVersion", version(ready.toString()), "categoryCodes", List.of("cleaning")), this.admin, 200)
			.json();
		assertThat(activated.get("status")).isEqualTo("ACTIVE");

		String path = PROVIDERS + "/" + ready;
		Map<String, Object> reason = new LinkedHashMap<>(Map.of("reason", "Test reason"));
		reason.put("lockVersion", version(ready.toString()));
		call(HttpMethod.POST, PROVIDER + "/suspension", path + "/suspension", reason, this.admin, 200);
		reason.put("lockVersion", version(ready.toString()));
		call(HttpMethod.POST, PROVIDER + "/suspension", path + "/suspension", reason, this.admin, 409);
		call(HttpMethod.POST, PROVIDER + "/reinstatement", path + "/reinstatement", reason, this.admin, 200);
		reason.put("lockVersion", version(ready.toString()));
		String deactivation = PROVIDER + "/category-activations/{categoryCode}/deactivation";
		call(HttpMethod.POST, deactivation, path + "/category-activations/cleaning/deactivation", reason, this.admin,
				200);
		reason.put("lockVersion", version(ready.toString()));
		call(HttpMethod.POST, deactivation, path + "/category-activations/cleaning/deactivation", reason, this.admin,
				409);
		call(HttpMethod.POST, PROVIDER + "/offboarding", path + "/offboarding", Map.of("lockVersion", 1), this.admin,
				400);
		Map<String, Object> offboarded = call(HttpMethod.POST, PROVIDER + "/offboarding", path + "/offboarding", reason,
				this.admin, 200)
			.json();
		assertThat(offboarded.get("status")).isEqualTo("OFFBOARDED");
		reason.put("lockVersion", version(ready.toString()));
		call(HttpMethod.POST, PROVIDER + "/reinstatement", path + "/reinstatement", reason, this.admin, 409);
	}

	@Test
	void theDocumentFlowMatchesTheContract() throws Exception {
		String providerId = this.fixtures.applicant().id().toString();
		String documents = PROVIDER + "/documents";
		String create = PROVIDERS + "/" + providerId + "/documents";
		LocalDate expiresOn = today().plusYears(2);

		call(HttpMethod.POST, documents, create, Map.of("kind", "IDENTITY_DOCUMENT", "idTypeCode", "NOT_A_TYPE"),
				this.admin, 422);
		call(HttpMethod.POST, documents, create, Map.of("kind", "IDENTITY_DOCUMENT"), this.admin, 400);
		call(HttpMethod.POST, documents, create, Map.of("kind", "IDENTITY_DOCUMENT", "idTypeCode", "FAYDA"), this.viewer,
				403);
		Map<String, Object> identity = call(HttpMethod.POST, documents, create, Map.of("kind", "IDENTITY_DOCUMENT",
				"idTypeCode", "FAYDA", "documentNumber", "TEST-0001", "expiresOn", expiresOn.toString()), this.admin, 201)
			.json();
		String documentId = (String) identity.get("id");
		String path = DOCUMENTS + "/" + documentId;

		call(HttpMethod.POST, DOCUMENT + "/submission", path + "/submission", lock(documentId), this.admin, 422);
		call(HttpMethod.POST, DOCUMENT + "/verification", path + "/verification", lock(documentId), this.admin, 409);
		call(HttpMethod.POST, DOCUMENT + "/files", path + "/files",
				Map.of("contentType", "text/html", "sizeBytes", 10, "sha256", "0".repeat(64)), this.admin, 400);
		call(HttpMethod.POST, DOCUMENT + "/files/{fileId}/completion",
				path + "/files/" + UuidV7.next() + "/completion", null, this.admin, 404);

		upload(documentId);
		call(HttpMethod.POST, DOCUMENT + "/submission", path + "/submission", lock(documentId), this.admin, 200);
		Map<String, Object> verified = call(HttpMethod.POST, DOCUMENT + "/verification", path + "/verification",
				lock(documentId), this.admin, 200)
			.json();
		assertThat(verified.get("status")).isEqualTo("VERIFIED");
		assertThat(verified.get("expiryWarningAt")).isNotNull();
		call(HttpMethod.POST, DOCUMENT + "/revocation", path + "/revocation",
				Map.of("lockVersion", documentVersion(documentId), "reason", "Test reason"), this.admin, 200);
		call(HttpMethod.POST, DOCUMENT + "/revocation", path + "/revocation",
				Map.of("lockVersion", documentVersion(documentId), "reason", "Test reason"), this.admin, 409);

		String health = (String) call(HttpMethod.POST, documents, create, Map.of("kind", "HEALTH_CERTIFICATE"), this.admin,
				201)
			.json()
			.get("id");
		upload(health);
		call(HttpMethod.POST, DOCUMENT + "/submission", DOCUMENTS + "/" + health + "/submission", lock(health),
				this.admin, 200);
		call(HttpMethod.POST, DOCUMENT + "/rejection", DOCUMENTS + "/" + health + "/rejection",
				Map.of("lockVersion", documentVersion(health), "reason", "Test reason", "messageToProvider",
						"Test message"),
				this.admin, 200);

		String police = (String) call(HttpMethod.POST, documents, create, Map.of("kind", "POLICE_CLEARANCE"), this.admin,
				201)
			.json()
			.get("id");
		call(HttpMethod.POST, DOCUMENT + "/withdrawal", DOCUMENTS + "/" + police + "/withdrawal",
				Map.of("lockVersion", documentVersion(police), "reason", "Test reason"), this.admin, 200);
		call(HttpMethod.POST, DOCUMENT + "/withdrawal", DOCUMENTS + "/" + police + "/withdrawal",
				Map.of("lockVersion", documentVersion(police), "reason", "Test reason"), this.admin, 409);

		// No new documents once the record is closed.
		UUID closedId = UUID.fromString(providerId);
		ProviderFixtures.inEthiopia(() -> this.fixtures.providers.closeApplication(closedId, this.fixtures.lockVersion(closedId),
				"Test reason", ProviderFixtures.STAFF, ProviderFixtures.ALL));
		call(HttpMethod.POST, documents, create, Map.of("kind", "IDENTITY_DOCUMENT", "idTypeCode", "FAYDA"), this.admin,
				409);
	}

	@Test
	void availabilityMatchesTheContract() {
		UUID id = this.fixtures.active().id();
		String path = PROVIDERS + "/" + id + "/availability";
		String unknown = PROVIDERS + "/" + UuidV7.next() + "/availability";
		LocalDate monday = nextMonday();

		Map<String, Object> none = call(HttpMethod.GET, AVAILABILITY, path, null, this.viewer, 200).json();
		assertThat(none.get("lockVersion")).isEqualTo(0);
		assertThat(none).doesNotContainKey("updatedBy");
		call(HttpMethod.GET, AVAILABILITY, path, null, this.other, 403);
		call(HttpMethod.GET, AVAILABILITY, unknown, null, this.admin, 404);

		String weekly = AVAILABILITY + "/weekly-pattern";
		Map<String, Object> pattern = Map.of("lockVersion", 0, "slots",
				List.of(slot("MONDAY", "08:00", "12:00"), slot("MONDAY", "13:00", "17:00")));
		call(HttpMethod.PUT, weekly, path + "/weekly-pattern", pattern, this.viewer, 403);
		Map<String, Object> replaced = call(HttpMethod.PUT, weekly, path + "/weekly-pattern", pattern, this.admin, 200)
			.json();
		assertThat(replaced.get("lockVersion")).isEqualTo(1);
		assertThat(replaced.get("updatedBy")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
			.containsEntry("type", "STAFF")
			.containsKey("staffId");
		call(HttpMethod.PUT, weekly, path + "/weekly-pattern", pattern, this.admin, 409);
		call(HttpMethod.PUT, weekly, path + "/weekly-pattern",
				Map.of("lockVersion", 1, "slots", List.of(slot("MONDAY", "08:00", "12:00"), slot("MONDAY", "11:00", "13:00"))),
				this.admin, 422);
		call(HttpMethod.PUT, weekly, path + "/weekly-pattern",
				Map.of("lockVersion", 1, "slots", List.of(slot("MONDAY", "12:00", "08:00"))), this.admin, 400);
		call(HttpMethod.PUT, weekly, path + "/weekly-pattern",
				Map.of("lockVersion", 1, "slots", List.of(slot("MONDAY", "24:00", "25:00"))), this.admin, 400);
		call(HttpMethod.PUT, weekly, unknown + "/weekly-pattern", pattern, this.admin, 404);

		String exceptions = AVAILABILITY + "/exceptions";
		call(HttpMethod.POST, exceptions, path + "/exceptions",
				Map.of("lockVersion", 1, "date", monday.toString(), "kind", "CHANGED_HOURS"), this.admin, 400);
		call(HttpMethod.POST, exceptions, path + "/exceptions", Map.of("lockVersion", 1, "date", monday.toString(),
				"kind", "DAY_OFF", "slots", List.of(Map.of("startTime", "08:00", "endTime", "09:00"))), this.admin, 400);
		call(HttpMethod.POST, exceptions, path + "/exceptions",
				Map.of("lockVersion", 1, "date", today().minusDays(1).toString(), "kind", "DAY_OFF"), this.admin, 422);
		Map<String, Object> changed = call(HttpMethod.POST, exceptions, path + "/exceptions",
				Map.of("lockVersion", 1, "date", monday.toString(), "kind", "CHANGED_HOURS", "slots",
						List.of(Map.of("startTime", "14:00", "endTime", "16:00"))),
				this.admin, 201)
			.json();
		call(HttpMethod.POST, exceptions, path + "/exceptions",
				Map.of("lockVersion", 2, "date", monday.toString(), "kind", "DAY_OFF"), this.admin, 422);
		@SuppressWarnings("unchecked")
		String exceptionId = (String) ((List<Map<String, Object>>) changed.get("exceptions")).getFirst().get("id");

		String calendar = AVAILABILITY + "/calendar";
		Map<String, Object> week = call(HttpMethod.GET, calendar,
				path + "/calendar?from=" + monday + "&to=" + monday.plusDays(6), null, this.viewer, 200)
			.json();
		assertThat((List<?>) week.get("days")).hasSize(7);
		call(HttpMethod.GET, calendar, path + "/calendar?from=" + monday + "&to=" + monday.plusDays(34), null, this.admin,
				200);
		call(HttpMethod.GET, calendar, path + "/calendar?from=" + monday + "&to=" + monday.plusDays(35), null, this.admin,
				400);
		call(HttpMethod.GET, calendar, path + "/calendar?from=" + monday + "&to=" + monday.minusDays(1), null, this.admin,
				400);
		call(HttpMethod.GET, calendar, path + "/calendar?from=" + monday, null, this.admin, 400);
		call(HttpMethod.GET, calendar, unknown + "/calendar?from=" + monday + "&to=" + monday, null, this.admin, 404);

		String exception = exceptions + "/{exceptionId}";
		call(HttpMethod.DELETE, exception, path + "/exceptions/" + exceptionId + "?lockVersion=1", null, this.admin, 409);
		call(HttpMethod.DELETE, exception, path + "/exceptions/" + exceptionId, null, this.admin, 400);
		call(HttpMethod.DELETE, exception, path + "/exceptions/" + UuidV7.next() + "?lockVersion=2", null, this.admin, 404);
		call(HttpMethod.DELETE, exception, path + "/exceptions/" + exceptionId + "?lockVersion=2", null, this.viewer, 403);
		Map<String, Object> removed = call(HttpMethod.DELETE, exception,
				path + "/exceptions/" + exceptionId + "?lockVersion=2", null, this.admin, 200)
			.json();
		assertThat((List<?>) removed.get("exceptions")).isEmpty();
	}

	@Test
	void leaveMatchesTheContract() {
		UUID id = this.fixtures.active().id();
		String leave = PROVIDER + "/leave-requests";
		String path = PROVIDERS + "/" + id + "/leave-requests";
		LocalDate monday = nextMonday();
		Map<String, Object> input = Map.of("startsOn", monday.toString(), "endsOn", monday.plusDays(2).toString(),
				"note", "Test note");

		call(HttpMethod.POST, leave, path, input, this.viewer, 403);
		call(HttpMethod.POST, leave, path, Map.of("startsOn", monday.toString()), this.admin, 400);
		call(HttpMethod.POST, leave, PROVIDERS + "/" + UuidV7.next() + "/leave-requests", input, this.admin, 404);
		Map<String, Object> requested = call(HttpMethod.POST, leave, path, input, this.admin, 201).json();
		assertThat(requested.get("status")).isEqualTo("REQUESTED");
		call(HttpMethod.POST, leave, path, input, this.admin, 422);
		String applicant = PROVIDERS + "/" + this.fixtures.applicant().id() + "/leave-requests";
		call(HttpMethod.POST, leave, applicant, input, this.admin, 409);

		call(HttpMethod.GET, leave, path, null, this.viewer, 200);
		call(HttpMethod.GET, leave, path + "?status=REQUESTED&status=APPROVED&limit=1", null, this.viewer, 200);
		call(HttpMethod.GET, leave, path + "?cursor=not-a-cursor", null, this.viewer, 400);
		call(HttpMethod.GET, LEAVE_QUEUE, LEAVE_QUEUE, null, this.viewer, 200);
		call(HttpMethod.GET, LEAVE_QUEUE, LEAVE_QUEUE + "?status=NOT_A_STATUS", null, this.viewer, 400);
		call(HttpMethod.GET, LEAVE_QUEUE, LEAVE_QUEUE, null, this.other, 403);

		String requestId = (String) requested.get("id");
		String decision = LEAVE_QUEUE + "/" + requestId;
		call(HttpMethod.POST, LEAVE_DECISION + "/decline", decision + "/decline", Map.of("lockVersion", 0), this.admin,
				400);
		call(HttpMethod.POST, LEAVE_DECISION + "/approval", decision + "/approval", Map.of("lockVersion", 0),
				this.viewer, 403);
		call(HttpMethod.POST, LEAVE_DECISION + "/approval", LEAVE_QUEUE + "/" + UuidV7.next() + "/approval",
				Map.of("lockVersion", 0), this.admin, 404);
		Map<String, Object> approved = call(HttpMethod.POST, LEAVE_DECISION + "/approval", decision + "/approval",
				Map.of("lockVersion", 0, "note", "Test note", "messageToProvider", "Test message"), this.admin, 200)
			.json();
		assertThat(approved.get("status")).isEqualTo("APPROVED");
		call(HttpMethod.POST, LEAVE_DECISION + "/approval", decision + "/approval", Map.of("lockVersion", 0), this.admin,
				409);
		call(HttpMethod.POST, LEAVE_DECISION + "/decline", decision + "/decline",
				Map.of("lockVersion", approved.get("lockVersion"), "messageToProvider", "Test message"), this.admin, 409);
		Map<String, Object> cancelled = call(HttpMethod.POST, LEAVE_DECISION + "/cancellation",
				decision + "/cancellation", Map.of("lockVersion", approved.get("lockVersion")), this.admin, 200)
			.json();
		assertThat(cancelled.get("status")).isEqualTo("CANCELLED");

		Map<String, Object> second = call(HttpMethod.POST, leave, path, input, this.admin, 201).json();
		Map<String, Object> declined = call(HttpMethod.POST, LEAVE_DECISION + "/decline",
				LEAVE_QUEUE + "/" + second.get("id") + "/decline",
				Map.of("lockVersion", 0, "messageToProvider", "Test message"), this.admin, 200)
			.json();
		assertThat(declined.get("status")).isEqualTo("DECLINED");
	}

	@Test
	void theProviderAppMatchesTheContract() throws Exception {
		UUID record = this.fixtures.active().id();
		String phone = ProviderFixtures.fakePhoneNumber();
		String provider = accountToken(phone, "PROVIDER");
		String customer = accountToken(ProviderFixtures.fakePhoneNumber(), "CUSTOMER");

		// Before the account is linked to a record, there is none to show.
		call(HttpMethod.GET, MY + "/profile", MY + "/profile", null, provider, 404);
		call(HttpMethod.GET, MY + "/profile", MY + "/profile", null, customer, 403);
		call(HttpMethod.GET, MY + "/profile", MY + "/profile", null, this.admin, 403);
		call(HttpMethod.GET, MY + "/profile", MY + "/profile", null, null, 401);
		this.fixtures.jdbc.sql("update providers set account_id = :account where id = :id")
			.param("account", UUID.fromString((String) this.api.me(provider).json().get("id")))
			.param("id", record)
			.update();

		IdentityApi.Answer profile = call(HttpMethod.GET, MY + "/profile", MY + "/profile", null, provider, 200);
		assertThat(profile.headers().getCacheControl()).isEqualTo("no-store");
		assertThat(profile.json().get("id")).isEqualTo(record.toString());
		assertThat(profile.json()).doesNotContainKeys("homeLocation", "statusReason", "stages");
		call(HttpMethod.GET, MY + "/profile", MY + "/profile", null, "UG", provider, 403);
		long version = ((Number) profile.json().get("lockVersion")).longValue();
		call(HttpMethod.PATCH, MY + "/profile", MY + "/profile", Map.of("lockVersion", version, "firstName", "Golf"),
				provider, 409);
		call(HttpMethod.PATCH, MY + "/profile", MY + "/profile",
				Map.of("lockVersion", version, "preferredZoneIds", List.of(UuidV7.next().toString())), provider, 422);
		call(HttpMethod.PATCH, MY + "/profile", MY + "/profile", Map.of("languages", List.of("en")), provider, 400);
		Map<String, Object> changed = call(HttpMethod.PATCH, MY + "/profile", MY + "/profile",
				Map.of("lockVersion", version, "languages", List.of("am", "en")), provider, 200)
			.json();
		assertThat(changed.get("languages")).isEqualTo(List.of("am", "en"));
		call(HttpMethod.PATCH, MY + "/profile", MY + "/profile", Map.of("lockVersion", version, "languages",
				List.of("am")), provider, 409);

		// Documents
		String documents = MY + "/documents";
		call(HttpMethod.POST, documents, documents, Map.of("kind", "IDENTITY_DOCUMENT"), provider, 400);
		call(HttpMethod.POST, documents, documents, Map.of("kind", "IDENTITY_DOCUMENT", "idTypeCode", "NOT_A_TYPE"),
				provider, 422);
		Map<String, Object> created = call(HttpMethod.POST, documents, documents,
				Map.of("kind", "IDENTITY_DOCUMENT", "idTypeCode", "FAYDA", "documentNumber", "TEST-0002"), provider, 201)
			.json();
		assertThat(created).doesNotContainKeys("documentNumber", "createdBy", "reviewNote");
		String documentId = (String) created.get("id");
		String document = documents + "/{documentId}";
		ensureBucket();
		IdentityApi.Answer slot = call(HttpMethod.POST, document + "/files", documents + "/" + documentId + "/files",
				Map.of("contentType", "application/pdf", "sizeBytes", 1024, "sha256", "0".repeat(64)), provider, 201);
		assertThat(slot.headers().getCacheControl()).isEqualTo("no-store");
		call(HttpMethod.POST, document + "/files", documents + "/" + documentId + "/files",
				Map.of("contentType", "text/html", "sizeBytes", 10, "sha256", "0".repeat(64)), provider, 400);
		call(HttpMethod.POST, document + "/files/{fileId}/completion",
				documents + "/" + documentId + "/files/" + UuidV7.next() + "/completion", null, provider, 404);
		call(HttpMethod.POST, document + "/submission", documents + "/" + documentId + "/submission",
				Map.of("lockVersion", created.get("lockVersion")), provider, 422);
		call(HttpMethod.GET, documents, documents, null, provider, 200);
		Map<String, Object> withdrawn = call(HttpMethod.POST, document + "/withdrawal",
				documents + "/" + documentId + "/withdrawal", Map.of("lockVersion", created.get("lockVersion")), provider,
				200)
			.json();
		assertThat(withdrawn.get("status")).isEqualTo("WITHDRAWN");
		// Another provider's document is not found.
		UUID theirs = this.fixtures.document(ProviderDocumentKind.HEALTH_CERTIFICATE, this.fixtures.applicant().id(), null)
			.id();
		call(HttpMethod.POST, document + "/withdrawal", documents + "/" + theirs + "/withdrawal",
				Map.of("lockVersion", 0), provider, 404);

		// Availability
		String availability = MY + "/availability";
		call(HttpMethod.GET, availability, availability, null, provider, 200);
		call(HttpMethod.GET, availability, availability, null, customer, 403);
		Map<String, Object> pattern = call(HttpMethod.PUT, availability + "/weekly-pattern",
				availability + "/weekly-pattern",
				Map.of("lockVersion", 0, "slots", List.of(slot("TUESDAY", "08:00", "12:00"))), provider, 200)
			.json();
		assertThat(pattern).doesNotContainKeys("providerId", "updatedBy");
		call(HttpMethod.PUT, availability + "/weekly-pattern", availability + "/weekly-pattern",
				Map.of("lockVersion", 0, "slots", List.of()), provider, 409);
		LocalDate monday = nextMonday();
		Map<String, Object> withException = call(HttpMethod.POST, availability + "/exceptions",
				availability + "/exceptions", Map.of("lockVersion", 1, "date", monday.toString(), "kind", "DAY_OFF"),
				provider, 201)
			.json();
		call(HttpMethod.POST, availability + "/exceptions", availability + "/exceptions",
				Map.of("lockVersion", 2, "date", monday.toString(), "kind", "DAY_OFF"), provider, 422);
		@SuppressWarnings("unchecked")
		Map<String, Object> exception = ((List<Map<String, Object>>) withException.get("exceptions")).getFirst();
		assertThat(exception).doesNotContainKeys("createdBy", "createdAt");
		String myException = availability + "/exceptions/{exceptionId}";
		call(HttpMethod.DELETE, myException, availability + "/exceptions/" + exception.get("id") + "?lockVersion=1",
				null, provider, 409);
		call(HttpMethod.DELETE, myException, availability + "/exceptions/" + UuidV7.next() + "?lockVersion=2", null,
				provider, 404);
		call(HttpMethod.DELETE, myException, availability + "/exceptions/" + exception.get("id") + "?lockVersion=2",
				null, provider, 200);

		// Leave
		String leave = MY + "/leave-requests";
		Map<String, Object> input = Map.of("startsOn", monday.toString(), "endsOn", monday.plusDays(1).toString());
		call(HttpMethod.POST, leave, leave, Map.of("startsOn", monday.toString()), provider, 400);
		Map<String, Object> mine = call(HttpMethod.POST, leave, leave, input, provider, 201).json();
		assertThat(mine).doesNotContainKeys("providerId", "requestedBy", "decisionNote");
		call(HttpMethod.POST, leave, leave, input, provider, 422);
		call(HttpMethod.GET, leave, leave, null, provider, 200);
		call(HttpMethod.GET, leave, leave + "?limit=101", null, provider, 400);
		String cancellation = leave + "/{leaveRequestId}/cancellation";
		LeaveRequestView theirLeave = this.fixtures.leaveRequest(this.fixtures.active().id(), monday, monday);
		call(HttpMethod.POST, cancellation, leave + "/" + theirLeave.id() + "/cancellation", Map.of("lockVersion", 0),
				provider, 404);
		call(HttpMethod.POST, cancellation, leave + "/" + mine.get("id") + "/cancellation", Map.of("lockVersion", 1),
				provider, 409);
		Map<String, Object> cancelled = call(HttpMethod.POST, cancellation, leave + "/" + mine.get("id") + "/cancellation",
				Map.of("lockVersion", 0), provider, 200)
			.json();
		assertThat(cancelled.get("status")).isEqualTo("CANCELLED");
		call(HttpMethod.POST, cancellation, leave + "/" + mine.get("id") + "/cancellation",
				Map.of("lockVersion", cancelled.get("lockVersion")), provider, 409);
	}

	@TestFactory
	Stream<DynamicTest> documentedExamplesMatchTheirSchemas() {
		List<DynamicTest> tests = new ArrayList<>();
		this.contract.pathItems().forEach((path, item) -> {
			if (!path.startsWith("/api/v1/admin/provider") && !path.startsWith(MY + "/")) {
				return;
			}
			for (String method : item.node().keySet()) {
				if (!Set.of("get", "post", "put", "patch", "delete").contains(method)
						|| OpenApiContract.isPlanned(item.child(method))) {
					continue;
				}
				for (String status : item.child(method).child("responses").node().keySet()) {
					OpenApiContract.Response response = this.contract.response(method, path, Integer.parseInt(status));
					if (!this.contract.resolve(response.node()).node().containsKey("content")) {
						continue;
					}
					for (String mediaType : response.mediaTypes()) {
						examples(response, mediaType).forEach((name, example) -> tests.add(DynamicTest.dynamicTest(
								method.toUpperCase(Locale.ROOT) + " " + path + " " + status + " " + name,
								() -> assertThat(this.contract.violations(example, response.schema(mediaType))).isEmpty())));
					}
				}
			}
		});
		assertThat(tests).hasSizeGreaterThan(20);
		return tests.stream();
	}

	/** A media type's documented examples by name: its {@code example}, or each of its {@code examples}. */
	private Map<String, @Nullable Object> examples(OpenApiContract.Response response, String mediaType) {
		Map<String, @Nullable Object> examples = new LinkedHashMap<>();
		if (response.example(mediaType) != null) {
			examples.put("example", response.example(mediaType));
		}
		OpenApiContract.Node content = this.contract.resolve(response.node()).child("content").child(mediaType);
		if (content.node().containsKey("examples")) {
			OpenApiContract.Node named = content.child("examples");
			for (String name : named.node().keySet()) {
				examples.put(name, this.contract.resolve(named.child(name)).node().get("value"));
			}
		}
		return examples;
	}

	// --- Helpers ---

	private static Map<String, Object> slot(String day, String startTime, String endTime) {
		return Map.of("day", day, "startTime", startTime, "endTime", endTime);
	}

	/** The first Monday after today in Addis Ababa: always in the future, whenever the tests run. */
	private LocalDate nextMonday() {
		return today().with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY));
	}

	/** Signs a customer or provider in with a phone OTP, as the apps do. */
	private String accountToken(String phone, String accountType) {
		IdentityApi.Answer challenge = this.api.requestCode(phone, accountType);
		String code = this.identity.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		IdentityApi.Answer signedIn = this.api.verifyCode(challenge.string("challengeId"), code, "test-device-provider");
		assertThat(signedIn.status()).as(signedIn.body()).isEqualTo(200);
		return signedIn.string("accessToken");
	}

	private IdentityApi.Answer createApplicant() {
		IdentityApi.Answer created = call(HttpMethod.POST, PROVIDERS, PROVIDERS,
				applicantInput(ProviderFixtures.fakePhoneNumber()), this.admin, 201);
		assertThat(created.json().get("status")).isEqualTo("APPLICANT");
		return created;
	}

	private static Map<String, Object> applicantInput(String phoneNumber) {
		Map<String, Object> input = new LinkedHashMap<>();
		input.put("applicationChannel", "WALK_IN");
		input.put("fullName", "Test Provider Bravo");
		input.put("firstName", "Bravo");
		input.put("phoneNumber", phoneNumber);
		input.put("languages", List.of("am"));
		input.put("appliedCategoryCodes", List.of("cleaning"));
		input.put("preferredZoneIds", List.of(BOLE.toString()));
		// A point in the illustrative Bole zone.
		input.put("homeLocation", Map.of("latitude", 8.995, "longitude", 38.8));
		return input;
	}

	private long version(String providerId) {
		return ((Number) this.api.get(PROVIDERS + "/" + providerId, "ET", this.admin).json().get("lockVersion"))
			.longValue();
	}

	private long documentVersion(String documentId) {
		return ((Number) this.api.get(DOCUMENTS + "/" + documentId, "ET", this.admin).json().get("lockVersion"))
			.longValue();
	}

	private Map<String, Object> lock(String documentId) {
		return Map.of("lockVersion", documentVersion(documentId));
	}

	private LocalDate today() {
		return LocalDate.ofInstant(this.clock.instant(), ADDIS_ABABA);
	}

	/** Uploads a small PDF the way a client would: request a slot, PUT the bytes, complete. */
	private void upload(String documentId) throws IOException, InterruptedException, NoSuchAlgorithmException {
		ensureBucket();
		byte[] content = """
				%PDF-1.4
				1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj
				2 0 obj << /Type /Pages /Kids [] /Count 0 >> endobj
				trailer << /Root 1 0 R >>
				%%EOF
				""".getBytes(StandardCharsets.US_ASCII);
		String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
		Map<String, Object> slot = call(HttpMethod.POST, DOCUMENT + "/files", DOCUMENTS + "/" + documentId + "/files",
				Map.of("contentType", "application/pdf", "sizeBytes", content.length, "sha256", sha256), this.admin, 201)
			.json();
		@SuppressWarnings("unchecked")
		Map<String, Object> upload = (Map<String, Object>) slot.get("upload");
		@SuppressWarnings("unchecked")
		Map<String, List<String>> headers = (Map<String, List<String>>) upload.get("headers");
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create((String) upload.get("url")))
			.PUT(HttpRequest.BodyPublishers.ofByteArray(content));
		headers.forEach((name, values) -> {
			// HttpClient sets Content-Length from the body itself.
			if (!name.equalsIgnoreCase("content-length")) {
				values.forEach(value -> request.header(name, value));
			}
		});
		HttpResponse<String> stored = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
		assertThat(stored.statusCode()).as(stored.body()).isEqualTo(200);
		@SuppressWarnings("unchecked")
		String fileId = (String) ((Map<String, Object>) slot.get("file")).get("id");
		Map<String, Object> completed = call(HttpMethod.POST, DOCUMENT + "/files/{fileId}/completion",
				DOCUMENTS + "/" + documentId + "/files/" + fileId + "/completion", null, this.admin, 200)
			.json();
		assertThat((List<?>) completed.get("files")).isNotEmpty();
	}

	/** Creates the test bucket in the object storage container. Production buckets are provisioned. */
	private void ensureBucket() {
		try (S3Client client = S3Client.builder()
			.endpointOverride(URI.create(property("endpoint")))
			.region(Region.of(property("region")))
			.forcePathStyle(true)
			.credentialsProvider(StaticCredentialsProvider
				.create(AwsBasicCredentials.create(property("access-key"), property("secret-key"))))
			.build()) {
			try {
				client.headBucket(request -> request.bucket(property("bucket")));
			}
			catch (S3Exception ex) {
				if (ex.statusCode() != 404) {
					throw ex;
				}
				client.createBucket(request -> request.bucket(property("bucket")));
			}
		}
	}

	private String property(String name) {
		return this.environment.getRequiredProperty("home-service.storage." + name);
	}

	private IdentityApi.Answer call(HttpMethod method, String contractPath, String path, @Nullable Object body,
			@Nullable String token, int status) {
		return call(method, contractPath, path, body, "ET", token, status);
	}

	private IdentityApi.Answer call(HttpMethod method, String contractPath, String path, @Nullable Object body,
			@Nullable String market, @Nullable String token, int status) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, market, token);

		assertThat(answer.status()).as("%s %s: %s", method, path, answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		assertThat(documented.mediaTypes()).as("%s %s media type", method, path).containsExactly(answer.contentType());
		assertThat(documented.headers()).as("%s %s headers", method, path)
			.allSatisfy(header -> assertThat(answer.headers().getFirst(header)).as(header).isNotNull());
		assertThat(this.contract.violations(answer.parsed(), documented.schema(answer.contentType())))
			.as("%s %s %s body", method, path, status)
			.isEmpty();
		return answer;
	}

}
