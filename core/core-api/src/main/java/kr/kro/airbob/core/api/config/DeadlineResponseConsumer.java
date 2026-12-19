package kr.kro.airbob.core.api.config;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;

import org.apache.hc.core5.concurrent.FutureCallback;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.EntityDetails;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.nio.AsyncResponseConsumer;
import org.apache.hc.core5.http.nio.CapacityChannel;
import org.apache.hc.core5.http.protocol.HttpContext;

/**
 * 요청마다 만들어져, 만든 때부터 기한이 지난 뒤 도착한 응답을 실패시키는 응답 소비자
 * 실패한 응답의 연결은 HTTP 클라이언트가 닫음
 * 기한 뒤 요청 취소가 전달되지 않는 경우(재사용한 연결, 연결 완료 콜백이 먼저 돈 새 연결, 400 이상 응답)에도 다음 바이트에서 연결을 닫으려고 둠
 */
final class DeadlineResponseConsumer implements AsyncResponseConsumer<ClassicHttpResponse> {

	private final AsyncResponseConsumer<ClassicHttpResponse> delegate;
	private final long deadline;

	DeadlineResponseConsumer(AsyncResponseConsumer<ClassicHttpResponse> delegate, Duration timeout) {
		this.delegate = delegate;
		this.deadline = System.nanoTime() + timeout.toNanos();
	}

	@Override
	public void consumeResponse(HttpResponse response, EntityDetails entityDetails, HttpContext context,
		FutureCallback<ClassicHttpResponse> resultCallback) throws HttpException, IOException {
		checkDeadline();
		delegate.consumeResponse(response, entityDetails, context, resultCallback);
	}

	@Override
	public void informationResponse(HttpResponse response, HttpContext context) throws HttpException, IOException {
		delegate.informationResponse(response, context);
	}

	@Override
	public void failed(Exception cause) {
		delegate.failed(cause);
	}

	@Override
	public void updateCapacity(CapacityChannel capacityChannel) throws IOException {
		delegate.updateCapacity(capacityChannel);
	}

	@Override
	public void consume(ByteBuffer src) throws IOException {
		checkDeadline();
		delegate.consume(src);
	}

	@Override
	public void streamEnd(List<? extends Header> trailers) throws HttpException, IOException {
		delegate.streamEnd(trailers);
	}

	@Override
	public void releaseResources() {
		delegate.releaseResources();
	}

	private void checkDeadline() throws SocketTimeoutException {
		if (System.nanoTime() - deadline > 0) {
			throw new SocketTimeoutException("Search response arrived after the deadline");
		}
	}
}
