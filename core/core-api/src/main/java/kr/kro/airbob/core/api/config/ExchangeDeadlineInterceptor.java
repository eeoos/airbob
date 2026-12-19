package kr.kro.airbob.core.api.config;

import java.io.IOException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.apache.hc.client5.http.async.AsyncExecCallback;
import org.apache.hc.client5.http.async.AsyncExecChain;
import org.apache.hc.client5.http.async.AsyncExecChainHandler;
import org.apache.hc.core5.http.EntityDetails;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.nio.AsyncDataConsumer;
import org.apache.hc.core5.http.nio.AsyncEntityProducer;
import org.apache.hc.core5.util.Timeout;

/**
 * 교환이 시작된 때부터 기한이 지나도 끝나지 않으면 그 교환의 연결을 버리는 실행 단계
 * 실행 단계의 맨 앞에 두어 자동 재시도·인증 재요청·응답 머리 해석·압축 해제가 응답을 어떻게 처리하든 기한에 연결을 닫음
 * 요청 future 취소가 HTTP 요청에 전달되지 않는 경우(재사용한 연결, 연결 완료 콜백이 먼저 돈 새 연결, 400 이상 응답)에도 연결을 닫으려고 둠
 * 교환이 먼저 끝나면 예약을 취소하고, 이미 반환한 연결은 discardEndpoint가 건드리지 않음
 */
final class ExchangeDeadlineInterceptor implements AsyncExecChainHandler {

	// 폐기 예약 전용 데몬 스레드 하나, 공용 풀이 바빠도 기한에 폐기하고 취소한 예약은 큐에서 바로 지움
	private static final ScheduledThreadPoolExecutor EXPIRIES = createExpiryScheduler();

	private final Timeout deadline;

	ExchangeDeadlineInterceptor(Timeout deadline) {
		this.deadline = deadline;
	}

	@Override
	public void execute(HttpRequest request, AsyncEntityProducer entityProducer, AsyncExecChain.Scope scope,
		AsyncExecChain chain, AsyncExecCallback callback) throws HttpException, IOException {
		ScheduledFuture<?> expiry = EXPIRIES.schedule(scope.execRuntime::discardEndpoint, deadline.getDuration(),
			deadline.getTimeUnit());
		try {
			chain.proceed(request, entityProducer, scope, new AsyncExecCallback() {

				@Override
				public AsyncDataConsumer handleResponse(HttpResponse response, EntityDetails entityDetails)
					throws HttpException, IOException {
					return callback.handleResponse(response, entityDetails);
				}

				@Override
				public void handleInformationResponse(HttpResponse response) throws HttpException, IOException {
					callback.handleInformationResponse(response);
				}

				@Override
				public void completed() {
					expiry.cancel(false);
					callback.completed();
				}

				@Override
				public void failed(Exception cause) {
					expiry.cancel(false);
					callback.failed(cause);
				}
			});
		} catch (HttpException | IOException | RuntimeException e) {
			expiry.cancel(false);
			throw e;
		}
	}

	private static ScheduledThreadPoolExecutor createExpiryScheduler() {
		ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1,
			Thread.ofPlatform().name("elasticsearch-exchange-deadline").daemon().factory());
		executor.setRemoveOnCancelPolicy(true);
		return executor;
	}
}
