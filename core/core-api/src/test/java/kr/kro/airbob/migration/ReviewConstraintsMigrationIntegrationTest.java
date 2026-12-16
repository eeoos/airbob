package kr.kro.airbob.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 리뷰 스키마 제약 마이그레이션 확인
 * V39는 코드가 지키는 규칙(필수 값, 평점 1~5, 상태 PUBLISHED·DELETE, 회원·숙소당 게시 리뷰 하나)을 어기는 옛 행을 지우고
 * 남은 게시 리뷰로 집계를 다시 만든 뒤 제약 추가
 * 끝 버전을 V39로 고정해 뒤 마이그레이션이 리뷰 테이블을 바꿔도 이 확인은 유지
 */
@Tag("context")
class ReviewConstraintsMigrationIntegrationTest {

	private static final String TIME = "'2026-12-16 01:00:00.123456'";

	private static final SharedContainers.Database CLEANUP_DATABASE = SharedContainers.createDatabase(
		"airbobdb_review_constraints_cleanup");
	private static final SharedContainers.Database CONSTRAINT_DATABASE = SharedContainers.createDatabase(
		"airbobdb_review_constraints");
	private static final SharedContainers.Database UNIQUE_DATABASE = SharedContainers.createDatabase(
		"airbobdb_review_published_unique");
	private static final SharedContainers.Database INTERRUPTED_DATABASE = SharedContainers.createDatabase(
		"airbobdb_review_constraints_interrupted");

	@Test
	@DisplayName("V39는 규칙을 어기는 옛 리뷰와 그 사진, 규칙을 어기는 사진을 지우고 나머지 행은 그대로 두며 집계를 남은 게시 리뷰로 다시 만든다")
	void deletesOnlyRowsBreakingTheRulesAndRebuildsSummaries() throws SQLException {
		flyway(CLEANUP_DATABASE, "38").migrate();
		List<String> keptReviews;
		List<String> keptImages;
		try (Connection connection = connect(CLEANUP_DATABASE); Statement statement = connection.createStatement()) {
			insertMembersAndAccommodations(statement);
			// 남을 행: 게시 리뷰, 같은 회원·숙소의 삭제 리뷰 둘, 다른 회원·다른 숙소의 게시 리뷰
			insertReview(statement, 100, "5", "10", "1", "'남길 리뷰'", "'PUBLISHED'", TIME);
			insertReview(statement, 101, "1", "10", "1", "'지운 리뷰'", "'DELETE'", TIME);
			insertReview(statement, 102, "2", "10", "1", "'또 지운 리뷰'", "'DELETE'", TIME);
			insertReview(statement, 103, "4", "10", "2", "'다른 회원'", "'PUBLISHED'", TIME);
			insertReview(statement, 104, "4", "11", "1", "'다른 숙소'", "'PUBLISHED'", TIME);
			insertReview(statement, 105, "4", "10", "3", "'세 번째 회원'", "'PUBLISHED'", TIME);
			// 지울 행: 빠진 값, 범위 밖 평점, 모르는 상태
			insertReview(statement, 200, "NULL", "12", "1", "'평점 없음'", "'PUBLISHED'", TIME);
			insertReview(statement, 201, "5", "NULL", "1", "'숙소 없음'", "'PUBLISHED'", TIME);
			insertReview(statement, 202, "5", "12", "NULL", "'작성자 없음'", "'PUBLISHED'", TIME);
			insertReview(statement, 203, "5", "12", "1", "NULL", "'PUBLISHED'", TIME);
			insertReview(statement, 204, "5", "12", "1", "'작성 시각 없음'", "'PUBLISHED'", "NULL");
			insertReview(statement, 205, "0", "12", "1", "'0점'", "'PUBLISHED'", TIME);
			insertReview(statement, 206, "6", "12", "1", "'6점'", "'DELETE'", TIME);
			insertReview(statement, 207, "5", "12", "1", "'숨김'", "'HIDDEN'", TIME);
			insertReview(statement, 208, "5", "12", "1", "'소문자 상태'", "'published'", TIME);
			// 같은 회원·숙소의 게시 리뷰는 규칙을 지키는 것 중 가장 작은 ID만 남음(99는 평점이 없어 먼저 지워짐)
			insertReview(statement, 99, "NULL", "10", "1", "'더 작은 ID'", "'PUBLISHED'", TIME);
			insertReview(statement, 300, "1", "10", "1", "'겹친 리뷰'", "'PUBLISHED'", TIME);
			insertReview(statement, 301, "1", "10", "1", "'또 겹친 리뷰'", "'PUBLISHED'", TIME);

			insertImage(statement, 400, "100", "'https://image/kept'", TIME);
			insertImage(statement, 401, "200", "'https://image/broken-review'", TIME);
			insertImage(statement, 402, "300", "'https://image/duplicated-review'", TIME);
			insertImage(statement, 403, "NULL", "'https://image/no-review'", TIME);
			insertImage(statement, 404, "100", "NULL", TIME);
			insertImage(statement, 405, "100", "'https://image/no-time'", "NULL");

			// 10은 지울 리뷰까지 센 값, 11은 집계 없음, 12는 게시 리뷰가 모두 지워질 숙소
			statement.executeUpdate("""
				INSERT INTO accommodation_review_summary (accommodation_id, total_review_count, rating_sum,
				    average_rating, created_at, updated_at)
				VALUES (10, 5, 15, 3.00, %1$s, %1$s), (12, 5, 20, 4.00, %1$s, %1$s)
				""".formatted(TIME));
			keptReviews = rows(statement, "SELECT * FROM review WHERE id BETWEEN 100 AND 105 ORDER BY id");
			keptImages = rows(statement, "SELECT * FROM review_image WHERE id = 400");
		}

		flyway(CLEANUP_DATABASE, "39").migrate();

		try (Connection connection = connect(CLEANUP_DATABASE); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT * FROM review ORDER BY id")).isEqualTo(keptReviews);
			assertThat(rows(statement, "SELECT * FROM review_image ORDER BY id")).isEqualTo(keptImages);
			assertThat(rows(statement, """
				SELECT accommodation_id, total_review_count, rating_sum, average_rating
				FROM accommodation_review_summary ORDER BY accommodation_id
				""")).containsExactly(
				"accommodation_id=10;total_review_count=3;rating_sum=13;average_rating=4.33;",
				"accommodation_id=11;total_review_count=1;rating_sum=4;average_rating=4.00;");
		}
	}

	@Test
	@DisplayName("V39 뒤에는 필수 값이 없는 행, 1~5 밖의 평점, 대소문자까지 같은 PUBLISHED·DELETE 밖의 상태를 DB가 거절하고 외래 키 셋은 그대로다")
	void rejectsRowsBreakingTheRulesAfterMigration() throws SQLException {
		flyway(CONSTRAINT_DATABASE, "39").migrate();

		try (Connection connection = connect(CONSTRAINT_DATABASE); Statement statement = connection.createStatement()) {
			assertThat(nullableColumns(statement, "review", "rating", "content", "member_id", "accommodation_id",
				"created_at")).isEmpty();
			assertThat(nullableColumns(statement, "review_image", "review_id", "image_url", "created_at")).isEmpty();
			assertThat(rows(statement, """
				SELECT CONSTRAINT_NAME, TABLE_NAME, COLUMN_NAME, REFERENCED_TABLE_NAME, REFERENCED_COLUMN_NAME
				FROM information_schema.KEY_COLUMN_USAGE
				WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('review', 'review_image')
				  AND REFERENCED_TABLE_NAME IS NOT NULL
				ORDER BY CONSTRAINT_NAME
				""")).containsExactly(
				foreignKey("FK_review_accommodation_id", "review", "accommodation_id", "accommodation"),
				foreignKey("FK_review_image_review_id", "review_image", "review_id", "review"),
				foreignKey("FK_review_member_id", "review", "member_id", "member"));

			insertMembersAndAccommodations(statement);
			for (String rating : List.of("0", "6")) {
				assertThatThrownBy(
					() -> insertReview(statement, 500, rating, "10", "1", "'본문'", "'PUBLISHED'", TIME))
					.as(rating).isInstanceOf(SQLException.class).hasMessageContaining("chk_review_rating");
			}
			for (String status : List.of("'HIDDEN'", "'published'")) {
				assertThatThrownBy(() -> insertReview(statement, 500, "5", "10", "1", "'본문'", status, TIME))
					.as(status).isInstanceOf(SQLException.class).hasMessageContaining("chk_review_status");
			}
		}
	}

	@Test
	@DisplayName("V39 뒤에는 같은 회원·숙소의 게시 리뷰가 둘이 될 수 없고, 삭제된 리뷰는 몇 개든 남으며 삭제한 뒤에는 다시 쓸 수 있다")
	void allowsOnePublishedReviewPerMemberAndAccommodation() throws SQLException {
		flyway(UNIQUE_DATABASE, "39").migrate();

		try (Connection connection = connect(UNIQUE_DATABASE); Statement statement = connection.createStatement()) {
			insertMembersAndAccommodations(statement);
			insertReview(statement, 1, "5", "10", "1", "'지운 리뷰'", "'DELETE'", TIME);
			insertReview(statement, 2, "5", "10", "1", "'또 지운 리뷰'", "'DELETE'", TIME);
			insertReview(statement, 3, "5", "10", "1", "'게시 리뷰'", "'PUBLISHED'", TIME);
			insertReview(statement, 4, "5", "10", "2", "'다른 회원'", "'PUBLISHED'", TIME);
			insertReview(statement, 5, "5", "11", "1", "'다른 숙소'", "'PUBLISHED'", TIME);

			assertThatThrownBy(() -> insertReview(statement, 6, "5", "10", "1", "'겹침'", "'PUBLISHED'", TIME))
				.isInstanceOf(SQLException.class)
				.hasMessageContaining("uk_review_member_accommodation_published");
			assertThatThrownBy(() -> statement.executeUpdate("UPDATE review SET status = 'PUBLISHED' WHERE id = 1"))
				.isInstanceOf(SQLException.class)
				.hasMessageContaining("uk_review_member_accommodation_published");

			statement.executeUpdate("UPDATE review SET status = 'DELETE' WHERE id = 3");
			insertReview(statement, 6, "4", "10", "1", "'다시 쓴 리뷰'", "'PUBLISHED'", TIME);

			assertThat(rows(statement, "SELECT id FROM review WHERE status = 'PUBLISHED' ORDER BY id"))
				.containsExactly("id=4;", "id=5;", "id=6;");
			// 새 유일 키가 회원 외래 키의 인덱스를 겸함
			assertThat(rows(statement, """
				SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS
				WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'review' AND COLUMN_NAME = 'member_id'
				""")).containsExactly("INDEX_NAME=uk_review_member_accommodation_published;");
		}
	}

	@Test
	@DisplayName("V39가 마지막 문장 직전에 끊겨도 처음부터 다시 실행해 끝까지 적용한다")
	void appliesAgainAfterInterruption() throws SQLException, IOException {
		flyway(INTERRUPTED_DATABASE, "38").migrate();
		try (Connection connection = connect(INTERRUPTED_DATABASE);
			Statement statement = connection.createStatement()) {
			insertMembersAndAccommodations(statement);
			insertReview(statement, 1, "5", "10", "1", "'남길 리뷰'", "'PUBLISHED'", TIME);
			insertReview(statement, 2, "5", "10", "1", "'겹친 리뷰'", "'PUBLISHED'", TIME);
			insertImage(statement, 3, "1", "'https://image/kept'", TIME);
			List<String> statements = v39Statements();
			for (String sql : statements.subList(0, statements.size() - 1)) {
				statement.execute(sql);
			}
		}

		flyway(INTERRUPTED_DATABASE, "39").migrate();

		try (Connection connection = connect(INTERRUPTED_DATABASE);
			Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT id FROM review")).containsExactly("id=1;");
			assertThat(rows(statement, "SELECT id FROM review_image")).containsExactly("id=3;");
			assertThat(rows(statement, """
				SELECT CONSTRAINT_NAME FROM information_schema.TABLE_CONSTRAINTS
				WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('review', 'review_image')
				  AND CONSTRAINT_TYPE <> 'PRIMARY KEY'
				ORDER BY CONSTRAINT_NAME
				""")).containsExactlyInAnyOrder("CONSTRAINT_NAME=chk_review_rating;",
				"CONSTRAINT_NAME=chk_review_status;", "CONSTRAINT_NAME=FK_review_accommodation_id;",
				"CONSTRAINT_NAME=FK_review_image_review_id;", "CONSTRAINT_NAME=FK_review_member_id;",
				"CONSTRAINT_NAME=uk_review_member_accommodation_published;");
		}
	}

	// V39 파일의 문장들, 주석에는 줄 끝 세미콜론이 없음
	private List<String> v39Statements() throws IOException {
		try (InputStream migration = getClass().getResourceAsStream(
			"/db/migration/V39__enforce_review_constraints.sql")) {
			String sql = new String(migration.readAllBytes(), StandardCharsets.UTF_8);
			return Arrays.stream(sql.split(";\\R")).filter(statement -> !statement.isBlank()).toList();
		}
	}

	private void insertMembersAndAccommodations(Statement statement) throws SQLException {
		statement.executeUpdate("""
			INSERT INTO member (id, nickname, role, status, updated_at)
			VALUES (1, 'first', 'MEMBER', 'ACTIVE', %1$s), (2, 'second', 'MEMBER', 'ACTIVE', %1$s),
			       (3, 'third', 'MEMBER', 'ACTIVE', %1$s)
			""".formatted(TIME));
		for (int id : List.of(10, 11, 12)) {
			statement.executeUpdate("""
				INSERT INTO accommodation (id, member_id, name, accommodation_uid, status,
				    check_in_time, check_out_time, time_zone_id, created_at, updated_at)
				VALUES (%1$d, 1, 'stay', UUID_TO_BIN(UUID()), 'PUBLISHED', '15:00:00', '11:00:00', 'Asia/Seoul',
				        %2$s, %2$s)
				""".formatted(id, TIME));
		}
	}

	// 값은 SQL 조각 그대로(NULL 포함)
	private void insertReview(Statement statement, long id, String rating, String accommodationId, String memberId,
		String content, String status, String createdAt) throws SQLException {
		statement.executeUpdate("""
			INSERT INTO review (id, rating, accommodation_id, member_id, content, status, created_at, updated_at)
			VALUES (%d, %s, %s, %s, %s, %s, %s, %s)
			""".formatted(id, rating, accommodationId, memberId, content, status, createdAt, TIME));
	}

	private void insertImage(Statement statement, long id, String reviewId, String imageUrl, String createdAt)
		throws SQLException {
		statement.executeUpdate("""
			INSERT INTO review_image (id, review_id, image_url, created_at, updated_at)
			VALUES (%d, %s, %s, %s, %s)
			""".formatted(id, reviewId, imageUrl, createdAt, TIME));
	}

	private String foreignKey(String name, String table, String column, String referencedTable) {
		return "CONSTRAINT_NAME=" + name + ";TABLE_NAME=" + table + ";COLUMN_NAME=" + column
			+ ";REFERENCED_TABLE_NAME=" + referencedTable + ";REFERENCED_COLUMN_NAME=id;";
	}

	private List<String> nullableColumns(Statement statement, String table, String... columns) throws SQLException {
		List<String> nullable = new ArrayList<>();
		for (String column : columns) {
			try (ResultSet result = statement.executeQuery("""
				SELECT IS_NULLABLE FROM information_schema.COLUMNS
				WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = '%s' AND COLUMN_NAME = '%s'
				""".formatted(table, column))) {
				assertThat(result.next()).as(table + "." + column).isTrue();
				if (!"NO".equals(result.getString(1))) {
					nullable.add(table + "." + column);
				}
			}
		}
		return nullable;
	}

	private List<String> rows(Statement statement, String sql) throws SQLException {
		List<String> rows = new ArrayList<>();
		try (ResultSet result = statement.executeQuery(sql)) {
			int columns = result.getMetaData().getColumnCount();
			while (result.next()) {
				StringBuilder row = new StringBuilder();
				for (int index = 1; index <= columns; index++) {
					row.append(result.getMetaData().getColumnName(index)).append('=').append(result.getString(index))
						.append(';');
				}
				rows.add(row.toString());
			}
		}
		return rows;
	}

	private Flyway flyway(SharedContainers.Database database, String target) {
		return Flyway.configure()
			.dataSource(database.jdbcUrl(), database.username(), database.password())
			.locations("classpath:db/migration")
			.target(target)
			.load();
	}

	private Connection connect(SharedContainers.Database database) throws SQLException {
		return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
	}
}
