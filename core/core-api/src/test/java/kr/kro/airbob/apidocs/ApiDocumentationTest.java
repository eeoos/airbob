package kr.kro.airbob.apidocs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.configuration.SpringDocPageableConfiguration;
import org.springdoc.core.configuration.SpringDocSortConfiguration;
import org.springdoc.core.configuration.SpringDocSpecPropertiesConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.webmvc.core.configuration.MultipleOpenApiSupportConfiguration;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springdoc.webmvc.ui.SwaggerConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.autoconfigure.data.web.SpringDataWebAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.WebMvcConfiguration;
import kr.kro.airbob.core.api.config.apidocs.OpenApiConfiguration;
import kr.kro.airbob.core.api.controller.GlobalExceptionHandler;
import kr.kro.airbob.core.api.security.AdminAuthInterceptor;
import kr.kro.airbob.core.api.security.CurrentMemberIdArgumentResolver;
import kr.kro.airbob.core.api.security.SessionAuthFilter;
import kr.kro.airbob.core.domain.accommodation.AccommodationCommandService;
import kr.kro.airbob.core.domain.accommodation.AccommodationImageService;
import kr.kro.airbob.core.domain.accommodation.AccommodationQueryService;
import kr.kro.airbob.core.domain.auth.AuthService;
import kr.kro.airbob.core.domain.auth.SessionAuthenticationService;
import kr.kro.airbob.core.domain.auth.SessionReader;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.domain.commoncode.CommonCodeAdminService;
import kr.kro.airbob.core.domain.commoncode.CommonCodeService;
import kr.kro.airbob.core.domain.coupon.CouponQueryService;
import kr.kro.airbob.core.domain.coupon.CouponService;
import kr.kro.airbob.core.domain.coupon.CouponSkipLockedIssueService;
import kr.kro.airbob.core.domain.coupon.CouponStockPreparationService;
import kr.kro.airbob.core.domain.member.MemberAdminService;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.domain.payment.PaymentCancellationCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewQueryService;
import kr.kro.airbob.core.domain.payment.PaymentOperationQueryService;
import kr.kro.airbob.core.domain.payment.PaymentOperationReceipt;
import kr.kro.airbob.core.domain.payment.PaymentOperationStatus;
import kr.kro.airbob.core.domain.payment.PaymentQueryService;
import kr.kro.airbob.core.domain.recentlyviewed.RecentlyViewedService;
import kr.kro.airbob.core.domain.reservation.ReservationCheckoutService;
import kr.kro.airbob.core.domain.reservation.ReservationHoldCommandService;
import kr.kro.airbob.core.domain.reservation.ReservationInventoryBusyException;
import kr.kro.airbob.core.domain.reservation.ReservationQueryService;
import kr.kro.airbob.core.domain.reservation.ReservationQuoteService;
import kr.kro.airbob.core.domain.review.ReviewImageService;
import kr.kro.airbob.core.domain.review.ReviewService;
import kr.kro.airbob.core.domain.search.AccommodationSearchService;
import kr.kro.airbob.core.domain.settlement.SettlementService;
import kr.kro.airbob.core.domain.statistics.RevenueStatsService;
import kr.kro.airbob.core.domain.wishlist.WishlistService;
import kr.kro.airbob.core.support.cursor.resolver.CouponCampaignCursorParamArgumentResolver;
import kr.kro.airbob.core.support.cursor.resolver.CursorParamArgumentResolver;
import kr.kro.airbob.core.support.cursor.resolver.ReviewCursorParamArgumentResolver;
import kr.kro.airbob.core.support.cursor.util.CursorDecoder;
import kr.kro.airbob.core.support.monitoring.QueryCountInterceptor;
import kr.kro.airbob.core.support.monitoring.QueryCountMetricRecorder;

@SpringBootTest(classes = ApiDocumentationTest.MvcApplication.class, properties = {
	"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@MockitoBean(types = {
	AccommodationCommandService.class,
	AccommodationImageService.class,
	AccommodationQueryService.class,
	AccommodationSearchService.class,
	AuthService.class,
	CommonCodeAdminService.class,
	CommonCodeService.class,
	CouponQueryService.class,
	CouponService.class,
	CouponSkipLockedIssueService.class,
	CouponStockPreparationService.class,
	MemberAdminService.class,
	MemberService.class,
	PaymentCancellationCommandService.class,
	PaymentOperationCommandService.class,
	PaymentOperationManualReviewCommandService.class,
	PaymentOperationManualReviewQueryService.class,
	PaymentOperationQueryService.class,
	PaymentQueryService.class,
	RecentlyViewedService.class,
	ReservationHoldCommandService.class,
	ReservationQuoteService.class,
	ReservationQueryService.class,
	ReservationCheckoutService.class,
	RevenueStatsService.class,
	ReviewImageService.class,
	ReviewService.class,
	SettlementService.class,
	WishlistService.class,
	QueryCountMetricRecorder.class
})
class ApiDocumentationTest {
	@Autowired
	MockMvc mvc;
	@Autowired
	ObjectMapper mapper;
	@Autowired
	ApplicationContext context;
	@Autowired
	RequestMappingHandlerMapping mappings;
	@Autowired
	SessionAuthFilter authFilter;
	@MockitoBean
	RedisTemplate<String, Object> redis;

	private static final UUID DOCUMENTATION_OPERATION_ID = UUID.fromString("00000000-0000-0000-0000-000000000040");
	private static final Cookie SESSION = new Cookie("SESSION_ID", "documentation-session");

	@BeforeEach
	void session() {
		ValueOperations<String, Object> values = mock(ValueOperations.class);
		given(redis.opsForValue()).willReturn(values);
		given(values.get("SESSION:documentation-session")).willReturn(10L);
		given(redis.hasKey("MEMBER_SESSION_ACTIVE:10")).willReturn(true);
	}

	@Test
	void exportValidatedContractsWithEveryRealControllerMapping() throws Exception {
		Set<String> actual = new HashSet<>();
		mappings.getHandlerMethods().forEach((mapping, handler) -> mapping.getPatternValues().stream()
			.filter(path -> path.startsWith("/api/v1/"))
			.forEach(
				path -> mapping.getMethodsCondition().getMethods().forEach(method -> actual.add(method + " " + path))));
		Set<String> documented = new HashSet<>();
		Set<String> operationIds = new HashSet<>();
		for (String group : new String[] {"client", "admin"}) {
			JsonNode spec = specification(group);
			mvc.perform(get("/v3/api-docs.yaml/" + group)).andExpect(status().isOk());
			assertThat(spec.path("openapi").asText()).startsWith("3.1.");
			assertThat(spec.at("/components/securitySchemes/sessionCookie/name").asText()).isEqualTo("SESSION_ID");
			assertLocalReferences(spec, spec);
			assertSchemaExamples(spec, spec.path("components").path("schemas"));
			var paths = spec.path("paths").fields();
			while (paths.hasNext()) {
				var path = paths.next();
				assertThat(path.getKey().startsWith("/api/v1/admin/")).isEqualTo(group.equals("admin"));
				var methods = path.getValue().fields();
				while (methods.hasNext()) {
					var method = methods.next();
					JsonNode operation = method.getValue();
					assertThat(documented.add(method.getKey().toUpperCase() + " " + path.getKey())).isTrue();
					assertThat(operation.path("summary").asText()).isNotBlank();
					assertThat(operation.path("description").asText()).isNotBlank();
					assertThat(operationIds.add(operation.path("operationId").asText())).isTrue();
					assertSecurityMatchesRealFilter(path.getKey(), method.getKey(), operation);
					for (JsonNode parameter : operation.path("parameters")) {
						if (parameter.path("in").asText().equals("query")) {
							assertThat(parameter.path("name").asText()).as(path.getKey()).isNotIn("memberId", "hostId",
								"actorMemberId", "cursorData");
						}
					}
					for (JsonNode response : operation.path("responses")) {
						JsonNode media = response.path("content").path("application/json");
						for (JsonNode example : media.path("examples")) {
							validateInstance(spec, media.path("schema"), example.path("value"));
						}
					}
				}
			}
			JsonNode meta = new ObjectMapper()
				.readTree(getClass().getResourceAsStream("/apidocs/openapi-3.1-schema.json"));
			assertThat(JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(meta).validate(spec))
				.isEmpty();
			Path out = Path.of(System.getProperty("airbob.openapi.output", "build/openapi"));
			Files.createDirectories(out);
			ObjectMapper yaml = new ObjectMapper(new YAMLFactory().disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
				.disable(YAMLGenerator.Feature.SPLIT_LINES));
			Files.writeString(out.resolve(group + ".yaml"),
				"# Generated by ./gradlew updateOpenApi. Edit Java sources, not this file.\n"
					+ yaml.writeValueAsString(sorted(spec)));
		}
		assertThat(documented).containsExactlyInAnyOrderElementsOf(actual);
	}

	@Test
	void documentsCursorAndAsyncPaymentContracts() throws Exception {
		JsonNode spec = specification("client");
		JsonNode coupons = spec.path("paths").path("/api/v1/coupons").path("get");
		Map<String, JsonNode> parameters = new TreeMap<>();
		coupons.path("parameters").forEach(p -> parameters.put(p.path("name").asText(), p));
		assertThat(parameters.keySet()).containsExactly("cursor", "size");
		assertThat(parameters.get("size").at("/schema/default").asInt()).isEqualTo(20);
		assertThat(parameters.get("size").at("/schema/maximum").asInt()).isEqualTo(50);
		JsonNode checkout = spec.path("paths").path("/api/v1/reservations").path("post");
		assertThat(checkout.path("parameters").findValuesAsText("name")).contains("Idempotency-Key");
		assertThat(spec.path("paths").path("/api/v1/payments/confirm").path("post").path("responses").has("202"))
			.isTrue();
		assertThat(spec.path("paths").path("/api/v1/reservations/{reservationUid}").path("post")
			.at("/responses/202/headers/Location").isMissingNode()).isFalse();
		assertThat(spec.toString()).doesNotContain("quote_expires_at", "Bearer", "bearerAuth");
	}

	@Test
	void generatedSchemaMatchesRealMvcResponses() throws Exception {
		JsonNode spec = specification("client");
		given(context.getBean(PaymentOperationCommandService.class).requestConfirmation(any(), anyLong()))
			.willReturn(new PaymentOperationReceipt(UUID.fromString("00000000-0000-0000-0000-000000000001"),
				PaymentOperationStatus.QUEUED, false));
		String body = mvc
			.perform(post("/api/v1/payments/confirm").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("""
					{"payment_key":"example-payment-key","order_id":"00000000-0000-0000-0000-000000000002",
					 "amount":10000,"payment_attempt_id":"00000000-0000-0000-0000-000000000003"}
					"""))
			.andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
		validateResponse(spec, "/api/v1/payments/confirm", "post", "202", body);
		assertThat(mapper.readTree(body).path("data").has("operation_id")).isTrue();
		assertThat(mapper.readTree(body).has("error")).isFalse();

		String issued = mvc.perform(post("/api/v1/coupons/1/issue").cookie(SESSION))
			.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		validateResponse(spec, "/api/v1/coupons/{couponId}/issue", "post", "201", issued);
		assertThat(mapper.readTree(issued)).isEqualTo(mapper.readTree("{\"success\":true}"));

		String invalid = mvc.perform(get("/api/v1/coupons").cookie(SESSION).param("size", "51"))
			.andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
		validateResponse(spec, "/api/v1/coupons", "get", "400", invalid);
		assertThat(mapper.readTree(invalid).at("/error/code").asText()).isEqualTo("C006");
	}

	@Test
	@DisplayName("문서 테스트 컨텍스트에서 Swagger UI를 제공한다")
	void servesSwaggerUi() throws Exception {
		mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
	}

	@Test
	@DisplayName("경로 변수 이름만 다른 OpenAPI 경로를 따로 만들지 않는다")
	void pathTemplatesStayDistinctWithoutVariableNames() throws Exception {
		Set<String> shapes = new HashSet<>();
		specification("client").path("paths").fieldNames()
			.forEachRemaining(value -> assertThat(shapes.add(value.replaceAll("\\{[^}]+}", "{}"))).as(value).isTrue());
	}

	@Test
	void everyJsonBodyOperationDocumentsMalformedMissingAndUnsupportedBodies() throws Exception {
		allowDocumentationAdmin();
		for (String group : List.of("client", "admin")) {
			JsonNode spec = specification(group);
			var paths = spec.path("paths").fields();
			while (paths.hasNext()) {
				var path = paths.next();
				var operations = path.getValue().fields();
				while (operations.hasNext()) {
					var operation = operations.next();
					if (!operation.getValue().at("/requestBody/content").has("application/json")) {
						continue;
					}
					String uri = documentationUri(path.getKey(), operation.getValue());
					for (String json : List.of("", "{")) {
						String body = mvc.perform(
							request(org.springframework.http.HttpMethod.valueOf(operation.getKey().toUpperCase()), uri)
								.cookie(SESSION).header("Idempotency-Key", "documentation-checkout")
								.contentType(MediaType.APPLICATION_JSON).content(json))
							.andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
						assertDocumentedError(spec, path.getKey(), operation.getKey(), "400", "C001", body);
					}
					String unsupported = mvc
						.perform(
							request(org.springframework.http.HttpMethod.valueOf(operation.getKey().toUpperCase()), uri)
								.cookie(SESSION).header("Idempotency-Key", "documentation-checkout")
								.contentType(MediaType.TEXT_PLAIN).content("{}"))
						.andExpect(status().isUnsupportedMediaType()).andReturn().getResponse().getContentAsString();
					assertDocumentedError(spec, path.getKey(), operation.getKey(), "415", "C011", unsupported);
				}
			}
		}
	}

	@Test
	void everyProtectedOperationEnforcesTheDocumentedSessionAndAdminGuards() throws Exception {
		for (String group : List.of("client", "admin")) {
			JsonNode spec = specification(group);
			var paths = spec.path("paths").fields();
			while (paths.hasNext()) {
				var path = paths.next();
				var operations = path.getValue().fields();
				while (operations.hasNext()) {
					var operation = operations.next();
					if (operation.getValue().path("security").isEmpty()) {
						continue;
					}
					String uri = documentationUri(path.getKey(), operation.getValue());
					var method = org.springframework.http.HttpMethod.valueOf(operation.getKey().toUpperCase());
					String absent = mvc.perform(request(method, uri)).andExpect(status().isUnauthorized())
						.andReturn().getResponse().getContentAsString();
					assertDocumentedError(spec, path.getKey(), operation.getKey(), "401", "M004", absent);
					String expired = mvc.perform(request(method, uri).cookie(new Cookie("SESSION_ID", "expired")))
						.andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
					assertDocumentedError(spec, path.getKey(), operation.getKey(), "401", "M004", expired);
					if (group.equals("admin")) {
						String forbidden = mvc.perform(request(method, uri).cookie(SESSION))
							.andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();
						assertDocumentedError(spec, path.getKey(), operation.getKey(), "403", "M006", forbidden);
					}
				}
			}
		}
	}

	@Test
	void allowedFrontendOriginsCanReadTheDocumentedRetryAndLocationHeaders() throws Exception {
		given(context.getBean(ReservationCheckoutService.class).checkout(any(), anyLong(), any()))
			.willThrow(new ReservationInventoryBusyException(new IllegalStateException("test contention")));
		var response = mvc.perform(post("/api/v1/reservations").cookie(SESSION)
			.header("Origin", "https://www.airbob.cloud").header("Idempotency-Key", "checkout-00000001")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"quote_uid\":\"00000000-0000-0000-0000-000000000010\"}"))
			.andExpect(status().isServiceUnavailable()).andExpect(header().string("Retry-After", "1"))
			.andExpect(header().string("Access-Control-Allow-Origin", "https://www.airbob.cloud"))
			.andExpect(header().string("Access-Control-Allow-Credentials", "true"))
			.andReturn().getResponse();
		assertThat(response.getHeader("Access-Control-Expose-Headers")).contains("Location", "Retry-After");
	}

	private String documentationUri(String path, JsonNode operation) {
		String uri = path;
		for (JsonNode parameter : operation.path("parameters")) {
			if (!parameter.path("in").asText().equals("path")) {
				continue;
			}
			String value = parameter.path("example").asText("101");
			if (parameter.at("/schema/format").asText().equals("uuid")) {
				value = DOCUMENTATION_OPERATION_ID.toString();
			}
			uri = uri.replace("{" + parameter.path("name").asText() + "}", value);
		}
		return uri;
	}

	private void allowDocumentationAdmin() {
		given(context.getBean(MemberService.class).isActiveAdmin(10L)).willReturn(true);
	}

	private JsonNode specification(String group) throws Exception {
		return new ObjectMapper().readTree(mvc.perform(get("/v3/api-docs/" + group))
			.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
	}

	private void assertDocumentedError(JsonNode spec, String path, String method, String status, String code,
		String body) throws Exception {
		validateResponse(spec, path, method, status, body);
		assertThat(mapper.readTree(body).at("/error/code").asText()).isEqualTo(code);
		assertThat(spec.path("paths").path(path).path(method).path("responses").path(status)
			.path("content").path("application/json").path("examples").has(code)).isTrue();
	}

	private void assertSecurityMatchesRealFilter(String path, String method, JsonNode operation) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest(method.toUpperCase(),
			path.replaceAll("\\{[^}]+}", "1"));
		MockHttpServletResponse response = new MockHttpServletResponse();
		AtomicBoolean allowed = new AtomicBoolean();
		authFilter.doFilter(request, response, (req, res) -> allowed.set(true));
		assertThat(operation.path("security").isEmpty()).as(method + " " + path).isEqualTo(allowed.get());
	}

	private void validateResponse(JsonNode spec, String path, String method, String status, String body)
		throws Exception {
		JsonNode schema = spec.path("paths").path(path).path(method).path("responses").path(status)
			.path("content").path("application/json").path("schema");
		assertThat(schema.isMissingNode()).as(path + " " + status).isFalse();
		validateInstance(spec, schema, mapper.readTree(body));
	}

	private void validateInstance(JsonNode spec, JsonNode schema, JsonNode body) {
		ObjectNode root = ((ObjectNode)schema).deepCopy();
		root.set("components", spec.path("components"));
		assertThat(JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(root).validate(body))
			.isEmpty();
	}

	private void assertSchemaExamples(JsonNode spec, JsonNode node) {
		if (node.isObject() && node.has("example")) {
			validateInstance(spec, node, node.get("example"));
		}
		node.forEach(child -> assertSchemaExamples(spec, child));
	}

	private void assertLocalReferences(JsonNode root, JsonNode node) {
		if (node.isObject() && node.has("$ref")) {
			String ref = node.path("$ref").asText();
			assertThat(ref).startsWith("#/");
			assertThat(root.at(ref.substring(1)).isMissingNode()).as(ref).isFalse();
		}
		node.forEach(child -> assertLocalReferences(root, child));
	}

	private JsonNode sorted(JsonNode node) {
		if (node.isObject()) {
			ObjectNode result = new ObjectMapper().createObjectNode();
			TreeMap<String, JsonNode> fields = new TreeMap<>();
			node.fields().forEachRemaining(entry -> fields.put(entry.getKey(), sorted(entry.getValue())));
			fields.forEach(result::set);
			return result;
		}
		if (node.isArray()) {
			var result = new ObjectMapper().createArrayNode();
			node.forEach(child -> result.add(sorted(child)));
			return result;
		}
		return node;
	}

	@Configuration(proxyBeanMethods = false)
	@ComponentScan(basePackages = "kr.kro.airbob.core.api.controller.v1", useDefaultFilters = false, includeFilters = @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = RestController.class), excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*\\$.*"))
	@ImportAutoConfiguration({PropertyPlaceholderAutoConfiguration.class, WebMvcAutoConfiguration.class,
		JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, ValidationAutoConfiguration.class,
		SpringDataWebAutoConfiguration.class, SpringDocConfiguration.class, SpringDocConfigProperties.class,
		SpringDocSpecPropertiesConfiguration.class, SpringDocWebMvcConfiguration.class,
		MultipleOpenApiSupportConfiguration.class,
		SpringDocPageableConfiguration.class, SpringDocSortConfiguration.class, SwaggerConfig.class,
		SwaggerUiConfigProperties.class, SwaggerUiOAuthProperties.class})
	@Import({OpenApiConfiguration.class, WebMvcConfiguration.class, GlobalExceptionHandler.class,
		SessionAuthFilter.class,
		SessionAuthenticationService.class, SessionReader.class, SessionRedisRepository.class, ClockConfiguration.class,
		AdminAuthInterceptor.class, QueryCountInterceptor.class, CurrentMemberIdArgumentResolver.class,
		CursorDecoder.class, CursorParamArgumentResolver.class, CouponCampaignCursorParamArgumentResolver.class,
		ReviewCursorParamArgumentResolver.class})
	static class MvcApplication {}
}
