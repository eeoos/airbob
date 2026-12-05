package kr.kro.airbob.core.domain.reservation.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import kr.kro.airbob.core.domain.reservation.ReservationCheckout;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

class ReservationCheckoutIdentityTest {

	private static final String IDEMPOTENCY_KEY = "checkout-key_2026.08:25";
	private static final ReservationCheckout BASE_REQUEST = new ReservationCheckout(
		UUID.fromString("fa1e54c6-201c-4d09-98b8-68eedfa921ae"),
		"조용한 방을 부탁드립니다.");

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {
		"",
		"1234567",
		"contains whitespace",
		"contains/slash",
		"한글키입니다"
	})
	void rejectsMissingShortOrUnsafeKeys(String rawKey) {
		assertThatThrownBy(() -> ReservationCheckoutIdentity.from(rawKey, BASE_REQUEST))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_INPUT_VALUE));
	}

	@Test
	void rejectsKeysLongerThan128Characters() {
		assertThatThrownBy(() -> ReservationCheckoutIdentity.from("a".repeat(129), BASE_REQUEST))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_INPUT_VALUE));
	}

	@Test
	void acceptsInclusiveKeyLengthBoundariesAndSafeCharacters() {
		ReservationCheckoutIdentity minimum = ReservationCheckoutIdentity.from("aB0._:-z", BASE_REQUEST);
		ReservationCheckoutIdentity maximum = ReservationCheckoutIdentity.from("a".repeat(128), BASE_REQUEST);

		assertThat(minimum.keyHash()).matches("[0-9a-f]{64}");
		assertThat(maximum.keyHash()).matches("[0-9a-f]{64}");
	}

	@Test
	void rejectsMissingReservationRequest() {
		assertThatThrownBy(() -> ReservationCheckoutIdentity.from(
			IDEMPOTENCY_KEY, (ReservationCheckout)null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_INPUT_VALUE));
	}

	@Test
	void hashesTheRawKeyWithoutRetainingOrExposingIt() {
		ReservationCheckoutIdentity identity = ReservationCheckoutIdentity.from(IDEMPOTENCY_KEY, BASE_REQUEST);
		ReservationCheckoutIdentity replay = ReservationCheckoutIdentity.from(IDEMPOTENCY_KEY, BASE_REQUEST);
		ReservationCheckoutIdentity anotherKey = ReservationCheckoutIdentity.from("another-checkout-key", BASE_REQUEST);

		assertThat(identity.keyHash())
			.matches("[0-9a-f]{64}")
			.doesNotContain(IDEMPOTENCY_KEY)
			.isEqualTo(replay.keyHash())
			.isNotEqualTo(anotherKey.keyHash());
		assertThat(identity.requestFingerprint())
			.matches("[0-9a-f]{64}")
			.doesNotContain(IDEMPOTENCY_KEY)
			.isEqualTo(replay.requestFingerprint());
		assertThat(identity.toString()).doesNotContain(IDEMPOTENCY_KEY);
	}

	@Test
	void fingerprintIncludesQuoteUidAndCheckoutMessage() {
		ReservationCheckout checkout = new ReservationCheckout(
			UUID.fromString("fa1e54c6-201c-4d09-98b8-68eedfa921ae"),
			"늦은 체크인 예정입니다");
		ReservationCheckout changedQuote = new ReservationCheckout(
			UUID.fromString("50a258ac-f741-47bc-a5eb-af7475f4336b"),
			checkout.requestMessage());
		ReservationCheckout changedMessage = new ReservationCheckout(
			checkout.quoteUid(),
			"조용한 방을 부탁드립니다");

		String fingerprint = fingerprint(checkout);

		assertThat(fingerprint).matches("[0-9a-f]{64}");
		assertThat(fingerprint(checkout)).isEqualTo(fingerprint);
		assertThat(fingerprint(changedQuote)).isNotEqualTo(fingerprint);
		assertThat(fingerprint(changedMessage)).isNotEqualTo(fingerprint);
	}

	@Test
	void preservesNullBoundariesInTheRequestFingerprint() {
		ReservationCheckout nullableMessage = new ReservationCheckout(
			BASE_REQUEST.quoteUid(), null);
		ReservationCheckout literalNull = new ReservationCheckout(
			BASE_REQUEST.quoteUid(), "null");

		assertThat(fingerprint(nullableMessage)).isNotEqualTo(fingerprint(literalNull));
	}

	private String fingerprint(ReservationCheckout request) {
		return ReservationCheckoutIdentity.from(IDEMPOTENCY_KEY, request).requestFingerprint();
	}
}
