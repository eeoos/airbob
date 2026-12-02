package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import kr.kro.airbob.test.api.DocumentationCoverage;
import kr.kro.airbob.test.api.RestDocsUtils;

class ApiDocumentationCoverageTest extends ControllerDocsTest {

	/**
	 * 테스트 작업 디렉터리(저장소 루트) 기준의 문서 원본 위치
	 */
	private static final Path DOCS = Path.of("core/core-api/src/docs/asciidoc");

	/**
	 * 아직 REST Docs로 옮기지 않은 API
	 * 도메인 PR마다 감소, 모두 옮기면 삭제
	 */
	private static final Set<String> PENDING = Set.of(
		"accommodation-host/delete-accommodation",
		"accommodation-host/delete-accommodation-image",
		"accommodation-host/get-host-accommodation-detail",
		"accommodation-host/get-host-accommodations",
		"accommodation-host/publish-accommodation",
		"accommodation-host/register-accommodation",
		"accommodation-host/unpublish-accommodation",
		"accommodation-host/update-accommodation",
		"accommodation-host/upload-accommodation-images",
		"accommodation-search/get-search-results",
		"accommodation/get-accommodation",
		"accommodation/get-accommodation-availability",
		"auth/get-my-info",
		"auth/login",
		"auth/logout",
		"common-code-admin/create",
		"common-code-admin/create-group",
		"common-code-admin/get-all",
		"common-code-admin/get-groups",
		"common-code-admin/update",
		"common-code-admin/update-group",
		"common-code/get-common-codes",
		"coupon-admin/change-quantity",
		"coupon-admin/create-coupon",
		"coupon-admin/delete-coupon",
		"coupon-admin/prepare-stock",
		"coupon-admin/update-coupon",
		"coupon/get-coupon-campaigns",
		"coupon/get-my-coupons",
		"coupon/issue-coupon",
		"member-admin/change-role",
		"member/signup",
		"payment-operation-admin/get-manual-review-queue",
		"payment-operation-admin/mark-not-paid",
		"payment-operation-admin/request-reconciliation",
		"payment-operation/get",
		"payment/confirm-payment",
		"payment/get-payment-by-order-id",
		"payment/get-payment-by-payment-key",
		"recently-viewed/add-recently-viewed",
		"recently-viewed/get-recently-viewed",
		"recently-viewed/remove-recently-viewed",
		"reservation-command/begin-payment-attempt",
		"reservation-command/cancel-reservation",
		"reservation-command/checkout",
		"reservation-command/create-quote",
		"reservation-command/release-hold",
		"reservation-guest/get-guest-reservation-detail",
		"reservation-guest/get-guest-reservations",
		"reservation-host/get-host-reservation-detail",
		"reservation-host/get-host-reservations",
		"revenue-stats/get-daily-revenue",
		"revenue-stats/recompute",
		"review/create-review",
		"review/delete-review",
		"review/delete-review-image",
		"review/get-reviews",
		"review/update-review",
		"review/upload-review-images",
		"settlement/backfill",
		"settlement/generate",
		"settlement/get-host-settlement-detail",
		"settlement/get-host-settlements",
		"settlement/get-host-summary",
		"settlement/get-settlements",
		"settlement/pay",
		"wishlist-accommodation/create-wishlist-accommodation",
		"wishlist-accommodation/delete-wishlist-accommodation",
		"wishlist-accommodation/get-membership",
		"wishlist-accommodation/get-wishlist-accommodations",
		"wishlist-accommodation/update-wishlist-accommodation",
		"wishlist/create-wishlist",
		"wishlist/delete-wishlist",
		"wishlist/get-wishlists",
		"wishlist/update-wishlist");

	@Autowired
	private RequestMappingHandlerMapping handlerMapping;

	@Test
	@DisplayName("모든 /api/v1 API는 문서(operation 스니펫 include)나 대기 목록 중 한쪽에만 있다")
	void everyApiIsDocumentedOrPending() throws IOException {
		assertThat(DocumentationCoverage.findProblems(findHandlers(),
			DocumentationCoverage.readIncludedOperations(DOCS.resolve("index.adoc")), PENDING)).isEmpty();
	}

	/**
	 * /api/v1 핸들러의 스니펫 id
	 * 오버로드처럼 서로 다른 핸들러가 같은 id를 만들면 하나만 문서화해도 통과하므로 실패 처리
	 */
	private Set<String> findHandlers() {
		Map<String, Set<String>> handlersById = new TreeMap<>();
		handlerMapping.getHandlerMethods().forEach((mapping, method) -> {
			if (mapping.getPatternValues().stream().anyMatch(path -> path.startsWith("/api/v1/"))) {
				handlersById.computeIfAbsent(RestDocsUtils.toSnippetId(method), id -> new TreeSet<>())
					.add(method.toString());
			}
		});
		assertThat(handlersById).as("snippet ids shared by different handlers")
			.allSatisfy((id, handlers) -> assertThat(handlers).as(id).hasSize(1));
		return handlersById.keySet();
	}
}
