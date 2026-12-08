package kr.kro.airbob.core.support.monitoring;

import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class QueryMonitoringJpaConfiguration {

	public static final String STATEMENT_INSPECTOR_PROPERTY = "hibernate.session_factory.statement_inspector";

	@Bean
	HibernatePropertiesCustomizer queryCountStatementInspectorCustomizer(
		SqlQueryStatementInspector sqlQueryStatementInspector) {
		return hibernateProperties -> hibernateProperties.put(STATEMENT_INSPECTOR_PROPERTY, sqlQueryStatementInspector);
	}
}
