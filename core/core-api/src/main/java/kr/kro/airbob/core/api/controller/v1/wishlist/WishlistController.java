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
import kr.kro.airbob.core.api.controller.v1.wishlist.request.WishlistRequestDto;
import kr.kro.airbob.core.api.controller.v1.wishlist.response.WishlistResponseDto;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.wishlist.WishlistService;
import kr.kro.airbob.core.domain.wishlist.WishlistSummaryPage;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class WishlistController {

	private final WishlistService wishlistService;

	@PostMapping("/v1/members/wishlists")
	@ResponseStatus(HttpStatus.CREATED)
	public ApiResponse<WishlistResponseDto.Create> createWishlist(
		@Valid
		@RequestBody
		WishlistRequestDto.Create request,
		@CurrentMemberId
		Long memberId) {
		Long wishlistId = wishlistService.createWishlist(request.name(), memberId);
		return ApiResponse.success(new WishlistResponseDto.Create(wishlistId));
	}

	@PatchMapping("/v1/members/wishlists/{wishlistId}")
	public ApiResponse<WishlistResponseDto.Update> updateWishlist(
		@PathVariable
		Long wishlistId,
		@Valid
		@RequestBody
		WishlistRequestDto.Update request,
		@CurrentMemberId
		Long memberId) {
		Long updatedId = wishlistService.updateWishlist(wishlistId, request.name(), memberId);

		return ApiResponse.success(new WishlistResponseDto.Update(updatedId));
	}

	@DeleteMapping("/v1/members/wishlists/{wishlistId}")
	public ApiResponse<Void> deleteWishlist(
		@PathVariable
		Long wishlistId,
		@CurrentMemberId
		Long memberId) {
		wishlistService.deleteWishlist(wishlistId, memberId);
		return ApiResponse.success();
	}

	@GetMapping("/v1/members/wishlists")
	public ApiResponse<WishlistResponseDto.WishlistInfos> getWishlists(
		@CursorParam
		CursorRequest.CursorPageRequest request,
		@RequestParam(required = false)
		Long accommodationId,
		@CurrentMemberId
		Long memberId) {
		WishlistSummaryPage page = wishlistService.getWishlists(request, memberId, accommodationId);
		return ApiResponse.success(
			WishlistResponseDto.WishlistInfos.from(page, accommodationId != null));
	}
}
