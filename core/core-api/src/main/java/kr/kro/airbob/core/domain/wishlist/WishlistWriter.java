package kr.kro.airbob.core.domain.wishlist;

import java.util.List;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.wishlist.repository.WishlistAccommodationRepository;
import kr.kro.airbob.core.domain.wishlist.repository.WishlistRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 위시리스트 쓰기 Implement 컴포넌트
 * 비정규화한 개수와 대표 숙소를 저장된 숙소와 맞춤
 * 호출자는 {@link WishlistReader}로 잠근 위시리스트를 넘김
 */
@Component
@RequiredArgsConstructor
public class WishlistWriter {

	private final WishlistRepository wishlistRepository;
	private final WishlistAccommodationRepository wishlistAccommodationRepository;

	public Wishlist create(Member member, String name) {
		return wishlistRepository.save(Wishlist.builder()
			.name(name)
			.member(member)
			.build());
	}

	/** 저장된 숙소를 한 번에 지우고 위시리스트를 삭제 상태로 표시 */
	public void delete(Wishlist wishlist) {
		List<WishlistAccommodation> wishlistAccommodations = wishlistAccommodationRepository
			.findAllByWishlistId(wishlist.getId());
		wishlistAccommodationRepository.deleteAllInBatch(wishlistAccommodations);
		wishlist.delete();
	}

	public WishlistAccommodation addAccommodation(Wishlist wishlist, Accommodation accommodation) {
		if (wishlistAccommodationRepository.existsByWishlistIdAndAccommodationId(
			wishlist.getId(), accommodation.getId())) {
			throw new CoreException(ErrorType.WISHLIST_ACCOMMODATION_DUPLICATE);
		}

		WishlistAccommodation saved = wishlistAccommodationRepository.save(WishlistAccommodation.builder()
			.wishlist(wishlist)
			.accommodation(accommodation)
			.build());

		// 반정규화: 개수 +1, 대표를 방금 추가한 숙소(=최신)로 설정
		wishlistRepository.incrementCountAndSetRepresentative(wishlist.getId(), accommodation.getId());
		return saved;
	}

	public void removeAccommodation(WishlistAccommodation wishlistAccommodation) {
		Long wishlistId = wishlistAccommodation.getWishlist().getId();
		Long removedAccommodationId = wishlistAccommodation.getAccommodation().getId();
		Long currentRepresentative = wishlistAccommodation.getWishlist().getRepresentativeAccommodationId();

		wishlistAccommodationRepository.delete(wishlistAccommodation);
		wishlistAccommodationRepository.flush(); // 대표 재선정 조회가 삭제 반영 후 실행되도록

		wishlistRepository.decrementCount(wishlistId);

		// 삭제된 숙소가 대표였을 때만 다음 최신 1건으로 재선정(없으면 null)
		if (removedAccommodationId.equals(currentRepresentative)) {
			Long newRepresentative = wishlistAccommodationRepository.findLatestAccommodationId(wishlistId);
			wishlistRepository.updateRepresentative(wishlistId, newRepresentative);
		}
	}
}
