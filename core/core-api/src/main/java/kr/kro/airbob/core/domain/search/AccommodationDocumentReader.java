package kr.kro.airbob.core.domain.search;

import java.io.IOException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeoutException;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.GeoLocation;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch._types.query_dsl.RangeRelation;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.reservation.policy.CheckInCutoff;
import kr.kro.airbob.core.domain.reservation.policy.StayTimeZones;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

/**
 * 숙소 색인 검색 구현 컴포넌트
 * 검색 엔진 장애는 빈 결과가 아니라 SEARCH_UNAVAILABLE(503)로 알림
 */
@Component
public class AccommodationDocumentReader {

	// 풀 대기·연결·응답을 합쳐 10초로 제한한 검색 조회 전용 클라이언트(ElasticsearchConfiguration)
	public static final String SEARCH_CLIENT = "accommodationSearchClient";

	private static final String INDEX = "accommodations";
	// 색인의 checkInTime 형식(hour_minute_second)
	private static final DateTimeFormatter CHECK_IN_TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

	private final ElasticsearchClient esClient;

	public AccommodationDocumentReader(
		@Qualifier(SEARCH_CLIENT)
		ElasticsearchClient esClient) {
		this.esClient = esClient;
	}

	public AccommodationDocumentHits search(
		AccommodationSearchCondition condition,
		StayTimeZones eligibleTimeZones,
		int page) {
		// 같은 점수는 숙소 ID 순이라 쪽을 넘겨도 순서가 바뀌지 않음
		SearchRequest searchReq = new SearchRequest.Builder()
			.index(INDEX)
			.query(buildQuery(condition, eligibleTimeZones))
			.sort(sort -> sort.score(score -> score.order(SortOrder.Desc)))
			.sort(sort -> sort.field(field -> field.field("accommodationId").order(SortOrder.Asc)))
			.from(page * AccommodationSearchPage.PAGE_SIZE)
			.size(AccommodationSearchPage.PAGE_SIZE)
			.build();

		SearchResponse<AccommodationDocument> res;
		try {
			res = esClient.search(searchReq, AccommodationDocument.class);
		} catch (IOException | ElasticsearchException e) {
			throw new CoreException(ErrorType.SEARCH_UNAVAILABLE, e);
		} catch (RuntimeException e) {
			// 연결 풀 대기 초과는 IOException이 아니라 시간 초과를 원인으로 감싼 RuntimeException
			if (e.getCause() instanceof TimeoutException) {
				throw new CoreException(ErrorType.SEARCH_UNAVAILABLE, e);
			}
			throw e;
		}

		List<AccommodationDocument> docs = res.hits().hits()
			.stream()
			.map(Hit::source)
			.filter(Objects::nonNull)
			.toList();

		long total = res.hits().total() != null ? res.hits().total().value() : docs.size();
		return new AccommodationDocumentHits(docs, total);
	}

	Query buildQuery(AccommodationSearchCondition condition, StayTimeZones eligibleTimeZones) {

		BoolQuery.Builder b = new BoolQuery.Builder();

		b.filter(f -> f.term(t -> t
			.field("status")
			.value(AccommodationStatus.PUBLISHED.name())));

		AccommodationSearchCondition.MapArea area = condition.mapArea();
		if (area != null) {
			b.filter(f -> f.geoBoundingBox(g -> g
				.field("location")
				.boundingBox(bb -> bb
					.tlbr(t -> t
						.topLeft(GeoLocation.of(gl -> gl.latlon(ll -> ll.lat(area.topLeftLat())
							.lon(area.topLeftLng()))))
						.bottomRight(GeoLocation.of(gl -> gl.latlon(ll -> ll.lat(area.bottomRightLat())
							.lon(area.bottomRightLng()))))))));
		}

		if (condition.hasDestination()) {
			b.must(m -> m.multiMatch(mm -> mm
				.query(condition.destination())
				.fields(
					"city^4",
					"district^3",
					"street^2",
					"country",
					"name^2",
					"description")));
		}

		if (condition.minPrice() != null || condition.maxPrice() != null) {
			b.filter(f -> f.range(r -> r
				.number(n -> {
					n.field("basePrice");
					if (condition.minPrice() != null)
						n.gte(condition.minPrice().doubleValue());
					if (condition.maxPrice() != null)
						n.lte(condition.maxPrice().doubleValue());
					return n;
				})));
		}

		if (condition.totalGuests() > 0) {
			b.filter(f -> f.range(r -> r
				.number(n -> n
					.field("maxGuests")
					.gte(condition.totalGuests()))));
		}

		if (condition.infantOccupancy() != null && condition.infantOccupancy() > 0) {
			b.filter(f -> f.range(r -> r
				.number(n -> n
					.field("maxInfants")
					.gte(condition.infantOccupancy().doubleValue()))));
		}

		if (condition.hasPet()) {
			b.filter(f -> f.range(r -> r
				.number(n -> n
					.field("maxPets")
					.gte(condition.petOccupancy().doubleValue()))));
		}

		if (condition.hasDateRange()) {
			b.filter(f -> f.terms(t -> t
				.field("timeZoneId")
				.terms(values -> values.value(toFieldValues(eligibleTimeZones.timeZoneIds())))));
			eligibleTimeZones.checkInTodayByCutoff().forEach((cutoff, timeZoneIds) -> b.mustNot(mn -> mn
				.bool(closed -> addClosedCheckIn(closed, cutoff, timeZoneIds))));
			b.mustNot(mn -> mn.range(r -> r
				.date(d -> d
					.field("reservationRanges")
					.gte(condition.checkIn().toString())
					.lt(condition.checkOut().toString())
					.relation(RangeRelation.Intersects))));
		}

		return new Query.Builder()
			.bool(b.build())
			.build();
	}

	// 체크인 날짜가 현지 오늘인 시간대 중 체크인 시각이 마감 기준에 걸리는 숙소
	private static BoolQuery.Builder addClosedCheckIn(BoolQuery.Builder closed, CheckInCutoff cutoff,
		Set<String> timeZoneIds) {
		closed.filter(f -> f.terms(t -> t
			.field("timeZoneId")
			.terms(values -> values.value(toFieldValues(timeZoneIds)))));
		closed.should(s -> s.range(r -> r.date(d -> d
			.field("checkInTime")
			.lte(format(cutoff.closedThrough())))));
		cutoff.closedRanges().forEach(range -> closed.should(s -> s.range(r -> r.date(d -> d
			.field("checkInTime")
			.gte(format(range.from()))
			.lte(format(range.through()))))));
		return closed.minimumShouldMatch("1");
	}

	private static List<FieldValue> toFieldValues(Set<String> timeZoneIds) {
		return timeZoneIds.stream()
			.sorted()
			.map(FieldValue::of)
			.toList();
	}

	private static String format(LocalTime time) {
		return time.format(CHECK_IN_TIME);
	}
}
