package kr.kro.airbob.core.api.controller.v1.wishlist;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.wishlist.request.WishlistAccommodationRequest;
import kr.kro.airbob.core.api.controller.v1.wishlist.response.WishlistAccommodationResponse;
import kr.kro.airbob.core.api.controller.v1.wishlist.response.WishlistResponse;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.wishlist.WishlistAccommodationPage;
import kr.kro.airbob.core.domain.wishlist.WishlistService;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class WishlistAccommodationController {

	private final WishlistService wishlistService;

	@GetMapping("/v1/members/wishlists/membership")
	public ResponseEntity<ApiResponse<WishlistResponse.Membership>> getMembership(
		@RequestParam
		Long accommodationId,
		@RequestParam(required = false)
		Long wishlistId,
		@CurrentMemberId
		Long memberId) {
		return ResponseEntity.ok(ApiResponse.success(WishlistResponse.Membership.from(
			wishlistService.getMembership(memberId, accommodationId, wishlistId))));
	}

	@PostMapping("/v1/members/wishlists/accommodations/{id}")
	public ResponseEntity<ApiResponse<WishlistAccommodationResponse.Create>> createWishlistAccommodation(
		@PathVariable("id")
		Long wishlistId,
		@Valid
		@RequestBody
		WishlistAccommodationRequest.Create request,
		@CurrentMemberId
		Long memberId) {
		Long wishlistAccommodationId = wishlistService.createWishlistAccommodation(wishlistId,
			request.accommodationId(), memberId);
		return ResponseEntity
			.ok(ApiResponse.success(new WishlistAccommodationResponse.Create(wishlistAccommodationId)));
	}

	@PatchMapping("/v1/members/wishlists/accommodations/{id}")
	public ResponseEntity<ApiResponse<WishlistAccommodationResponse.Update>> updateWishlistAccommodation(
		@PathVariable("id")
		Long wishlistAccommodationId,
		@Valid
		@RequestBody
		WishlistAccommodationRequest.Update request,
		@CurrentMemberId
		Long memberId) {
		Long updatedId = wishlistService.updateWishlistAccommodation(wishlistAccommodationId, request.memo(), memberId);

		return ResponseEntity.ok(ApiResponse.success(new WishlistAccommodationResponse.Update(updatedId)));
	}

	@DeleteMapping("/v1/members/wishlists/accommodations/{id}")
	public ResponseEntity<ApiResponse<Void>> deleteWishlistAccommodation(
		@PathVariable("id")
		Long wishlistAccommodationId,
		@CurrentMemberId
		Long memberId) {
		wishlistService.deleteWishlistAccommodation(wishlistAccommodationId, memberId);

		return ResponseEntity.ok(ApiResponse.success());
	}

	@GetMapping("/v1/members/wishlists/accommodations/{id}")
	public ResponseEntity<ApiResponse<WishlistAccommodationResponse.WishlistAccommodationInfos>> getWishlistAccommodations(
		@CursorParam
		CursorRequest.CursorPageRequest request,
		@PathVariable("id")
		Long wishlistId,
		@CurrentMemberId
		Long memberId) {
		WishlistAccommodationPage page = wishlistService.getWishlistAccommodations(wishlistId, request, memberId);

		return ResponseEntity
			.ok(ApiResponse.success(WishlistAccommodationResponse.WishlistAccommodationInfos.from(page)));
	}
}
