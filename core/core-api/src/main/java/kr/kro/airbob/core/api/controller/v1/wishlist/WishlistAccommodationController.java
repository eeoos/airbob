package kr.kro.airbob.core.api.controller.v1.wishlist;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.wishlist.request.WishlistAccommodationRequestDto;
import kr.kro.airbob.core.api.controller.v1.wishlist.response.WishlistAccommodationResponseDto;
import kr.kro.airbob.core.api.controller.v1.wishlist.response.WishlistResponseDto;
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
	public ApiResponse<WishlistResponseDto.Membership> getMembership(
		@RequestParam
		Long accommodationId,
		@RequestParam(required = false)
		Long wishlistId,
		@CurrentMemberId
		Long memberId) {
		return ApiResponse.success(WishlistResponseDto.Membership.from(
			wishlistService.getMembership(memberId, accommodationId, wishlistId)));
	}

	// 옛 경로는 프런트가 목록 아래 경로로 옮길 때까지 유지, 이후 정리 PR에서 삭제
	@PostMapping({"/v1/members/wishlists/{wishlistId}/accommodations",
		"/v1/members/wishlists/accommodations/{wishlistId}"})
	@ResponseStatus(HttpStatus.CREATED)
	public ApiResponse<WishlistAccommodationResponseDto.Create> createWishlistAccommodation(
		@PathVariable
		Long wishlistId,
		@Valid
		@RequestBody
		WishlistAccommodationRequestDto.Create request,
		@CurrentMemberId
		Long memberId) {
		Long wishlistAccommodationId = wishlistService.createWishlistAccommodation(wishlistId,
			request.accommodationId(), memberId);
		return ApiResponse.success(new WishlistAccommodationResponseDto.Create(wishlistAccommodationId));
	}

	@PatchMapping("/v1/members/wishlists/accommodations/{id}")
	public ApiResponse<WishlistAccommodationResponseDto.Update> updateWishlistAccommodation(
		@PathVariable("id")
		Long wishlistAccommodationId,
		@Valid
		@RequestBody
		WishlistAccommodationRequestDto.Update request,
		@CurrentMemberId
		Long memberId) {
		Long updatedId = wishlistService.updateWishlistAccommodation(wishlistAccommodationId, request.memo(), memberId);

		return ApiResponse.success(new WishlistAccommodationResponseDto.Update(updatedId));
	}

	@DeleteMapping("/v1/members/wishlists/accommodations/{id}")
	public ApiResponse<Void> deleteWishlistAccommodation(
		@PathVariable("id")
		Long wishlistAccommodationId,
		@CurrentMemberId
		Long memberId) {
		wishlistService.deleteWishlistAccommodation(wishlistAccommodationId, memberId);

		return ApiResponse.success();
	}

	// 옛 경로는 프런트가 목록 아래 경로로 옮길 때까지 유지, 이후 정리 PR에서 삭제
	@GetMapping({"/v1/members/wishlists/{wishlistId}/accommodations",
		"/v1/members/wishlists/accommodations/{wishlistId}"})
	public ApiResponse<WishlistAccommodationResponseDto.WishlistAccommodationInfos> getWishlistAccommodations(
		@CursorParam
		CursorRequest.CursorPageRequest request,
		@PathVariable
		Long wishlistId,
		@CurrentMemberId
		Long memberId) {
		WishlistAccommodationPage page = wishlistService.getWishlistAccommodations(wishlistId, request, memberId);

		return ApiResponse.success(WishlistAccommodationResponseDto.WishlistAccommodationInfos.from(page));
	}
}
