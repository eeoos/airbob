package kr.kro.airbob.core.domain.wishlist.repository.querydsl;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;

import kr.kro.airbob.core.domain.wishlist.WishlistAccommodationItem;

public interface WishlistAccommodationRepositoryCustom {
	Slice<WishlistAccommodationItem> findAccommodationsInWishlist(
		Long wishlistId, Long lastId, LocalDateTime lastCreatedAt, Pageable pageable);

	Set<Long> findAccommodationIdsByMemberIdAndAccommodationIds(Long memberId, List<Long> accommodationIds);
}
