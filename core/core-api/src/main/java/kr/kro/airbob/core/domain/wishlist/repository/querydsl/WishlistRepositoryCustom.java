package kr.kro.airbob.core.domain.wishlist.repository.querydsl;

import java.time.LocalDateTime;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;

import kr.kro.airbob.core.domain.wishlist.WishlistStatus;
import kr.kro.airbob.core.domain.wishlist.WishlistSummary;

public interface WishlistRepositoryCustom {

	Slice<WishlistSummary> findSummariesByMemberIdAndStatusWithCursor(
		Long memberId,
		WishlistStatus status,
		Long lastId,
		LocalDateTime lastCreatedAt,
		Long accommodationId,
		Pageable pageable);
}
