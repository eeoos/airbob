package kr.kro.airbob.core.domain.wishlist;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 64비트 최댓값 연결 ID 시나리오
 * 그 ID로 행을 넣으면 연결 테이블의 자동 증가 값이 끝에 닿아 같은 클래스의 다른 추가가 실패하므로 따로 둠
 * 이 클래스의 연결은 모두 ID를 지정해 넣음(공유 DB는 다음 클래스 시작 전 TRUNCATE로 자동 증가 값까지 되돌아감)
 */
@DisplayName("위시리스트 아주 큰 연결 ID 시나리오(HTTP·MySQL)")
class WishlistLargeIdApiIntegrationTest extends WishlistApiScenarioSupport {

	private static final long MAX_ID = Long.MAX_VALUE;

	private long saveLinkWithMaxId() {
		insertPublished(101);
		long wishlistId = createWishlist(OWNER, "여행");
		jdbc.update("""
			INSERT INTO wishlist_accommodation (id, wishlist_id, accommodation_id, created_at, updated_at)
			VALUES (?, ?, 101, NOW(6), NOW(6))
			""", MAX_ID, wishlistId);
		return wishlistId;
	}

	@Test
	@DisplayName("64비트 최댓값 연결 ID도 형식 오류 없이 메모를 바꾸고 지운다")
	void handlesMaxLinkId() {
		long wishlistId = saveLinkWithMaxId();

		assertThat(changeMemo(OWNER, MAX_ID, "창가").status()).isEqualTo(200);
		assertThat(storedMemo(MAX_ID)).isEqualTo("창가");
		assertThat(remove(OWNER, MAX_ID).status()).isEqualTo(200);
		assertThat(linkCount(wishlistId)).isZero();
	}

	@Test
	@DisplayName("64비트 최댓값 연결 ID가 없으면 메모 변경과 삭제 모두 404(W003)다")
	void reportsMissingMaxLinkId() {
		assertThat(changeMemo(OWNER, MAX_ID, "창가").code()).isEqualTo("W003");
		assertThat(remove(OWNER, MAX_ID).code()).isEqualTo("W003");
	}
}
