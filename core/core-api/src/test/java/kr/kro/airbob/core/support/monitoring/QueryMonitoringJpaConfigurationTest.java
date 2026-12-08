package kr.kro.airbob.core.support.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;

@DisplayName("쿼리 모니터링 JPA 설정 테스트")
class QueryMonitoringJpaConfigurationTest {

	@Test
	@DisplayName("Spring이 관리하는 StatementInspector 인스턴스를 Hibernate 설정에 등록한다")
	void registersSpringManagedStatementInspector() {
		QueryMonitoringJpaConfiguration config = new QueryMonitoringJpaConfiguration();
		SqlQueryStatementInspector inspector = new SqlQueryStatementInspector();
		HibernatePropertiesCustomizer customizer = config.queryCountStatementInspectorCustomizer(inspector);
		Map<String, Object> hibernateProperties = new HashMap<>();

		customizer.customize(hibernateProperties);

		assertThat(hibernateProperties)
			.containsEntry(QueryMonitoringJpaConfiguration.STATEMENT_INSPECTOR_PROPERTY, inspector);
	}
}
