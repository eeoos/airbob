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
 * 호출자는 {@link WishlistReader}로 잠근 위시리스트를 넘김
 * 숙소 수와 표지는 조회할 때 계산하므로 저장하지 않음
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
		return wishlistAccommodationRepository.save(WishlistAccommodation.builder()
			.wishlist(wishlist)
			.accommodation(accommodation)
			.build());
	}

	public void removeAccommodation(WishlistAccommodation wishlistAccommodation) {
		wishlistAccommodationRepository.delete(wishlistAccommodation);
	}
}
