package kr.kro.airbob.core.api.config;

import org.apache.catalina.Pipeline;
import org.apache.catalina.Valve;
import org.apache.catalina.core.StandardHost;
import org.apache.catalina.valves.ErrorReportValve;
import org.springframework.boot.tomcat.ConfigurableTomcatWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.api.controller.ContainerErrorReportValve;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

/**
 * Tomcat 호스트의 HTML 오류 보고 밸브를 공통 봉투 밸브(ContainerErrorReportValve)로 교체
 * Boot가 호스트에 더하는 밸브(spring.web.error.include-stacktrace=never, 기본값)를 지우려고 Boot의 사용자 정의(순서 0) 뒤에 실행
 * 호스트가 시작할 때 기본 밸브를 다시 더하지 않도록 호스트의 오류 보고 밸브 클래스도 바꿈
 */
@Component
@RequiredArgsConstructor
public class ContainerErrorReportCustomizer
	implements WebServerFactoryCustomizer<ConfigurableTomcatWebServerFactory>, Ordered {

	private final ObjectMapper objectMapper;

	@Override
	public void customize(ConfigurableTomcatWebServerFactory factory) {
		factory.addContextCustomizers(context -> {
			Pipeline pipeline = context.getParent().getPipeline();
			for (Valve valve : pipeline.getValves()) {
				if (valve instanceof ErrorReportValve) {
					pipeline.removeValve(valve);
				}
			}
			pipeline.addValve(new ContainerErrorReportValve(objectMapper));
			if (context.getParent() instanceof StandardHost host) {
				host.setErrorReportValveClass(ContainerErrorReportValve.class.getName());
			}
		});
	}

	@Override
	public int getOrder() {
		return Ordered.LOWEST_PRECEDENCE;
	}
}
