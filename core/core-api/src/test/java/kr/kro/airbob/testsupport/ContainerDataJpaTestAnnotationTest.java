package kr.kro.airbob.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;

@ContainerDataJpaTest(properties = "airbob.test.container-data-jpa-probe=passed", showSql = false)
@ActiveProfiles("test")
// 저장소 스캔에 포함되는 QueryDSL 저장소가 JPAQueryFactory와 Clock 필요
@Import({ClockConfiguration.class, QueryDslConfiguration.class})
@DisplayName("@ContainerDataJpaTest 합성 어노테이션")
class ContainerDataJpaTestAnnotationTest {

	@Autowired
	private Environment environment;

	@Autowired
	private DataSource dataSource;

	@Test
	@DisplayName("properties를 @DataJpaTest의 속성으로 전달한다")
	void passesPropertiesToDataJpaTest() {
		assertThat(environment.getProperty("airbob.test.container-data-jpa-probe")).isEqualTo("passed");
	}

	@Test
	@DisplayName("showSql을 @DataJpaTest의 속성으로 전달한다")
	void passesShowSqlToDataJpaTest() {
		assertThat(environment.getProperty("spring.jpa.show-sql")).isEqualTo("false");
	}

	@Test
	@DisplayName("테스트 DB로 바꾸지 않고 공유 MySQL에 연결한다")
	void connectsToSharedMysql() throws SQLException {
		try (Connection connection = dataSource.getConnection()) {
			assertThat(connection.getMetaData().getURL()).isEqualTo(SharedContainers.MYSQL.getJdbcUrl());
		}
	}
}
