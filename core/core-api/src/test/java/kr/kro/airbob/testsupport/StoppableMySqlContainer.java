package kr.kro.airbob.testsupport;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.testcontainers.mysql.MySQLContainer;

/**
 * 같은 호스트 포트와 데이터로 멈췄다 다시 띄울 수 있는 MySQL
 * MySQL을 멈추는 테스트가 SharedContainers.MYSQL 대신 자기 것을 띄울 때 사용
 * Docker가 다시 띄울 때 임의 포트를 새로 매기므로 빈 포트를 골라 고정
 */
@Tag("context")
public final class StoppableMySqlContainer extends MySQLContainer {

	public StoppableMySqlContainer(String databaseName) {
		super("mysql:8.4.11");
		withDatabaseName(databaseName);
		withCommand("--log-bin-trust-function-creators=1");
		setPortBindings(List.of(findFreePort() + ":3306"));
	}

	public void halt() {
		getDockerClient().stopContainerCmd(getContainerId()).withTimeout(20).exec();
	}

	public void resume() {
		getDockerClient().startContainerCmd(getContainerId()).exec();
	}

	private static int findFreePort() {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		} catch (IOException exception) {
			throw new IllegalStateException("Failed to find a free port", exception);
		}
	}
}
