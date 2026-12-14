package kr.kro.airbob.core.support.messaging.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

class OciDeploymentContractTest {

	private static final List<String> DEPLOYMENT_SCRIPTS = List.of(
		"deploy-oci.sh", "sync-oci-deployment-assets.sh", "preflight-reservation-inventory-cutover.sh",
		"reindex-accommodations.sh", "init-ssl.sh");

	@TempDir
	Path tempDir;

	@Test
	@DisplayName("CD는 checkout한 OCI 배포 자산을 동기화한 뒤 저장소의 배포 스크립트를 실행한다")
	void deploysReviewedOciAssets() throws IOException {
		String workflow = read(".github/workflows/cd.yml");
		String deployJob = workflow.substring(workflow.indexOf("  deploy-oci:"));

		assertThat(deployJob)
			.contains("uses: actions/checkout@11d5960a326750d5838078e36cf38b85af677262")
			.contains("persist-credentials: false")
			.contains("sh scripts/sync-oci-deployment-assets.sh")
			.contains("sh \"$HOME/airbob/scripts/deploy-oci.sh\"")
			.contains("if: always()", "docker logout ghcr.io")
			.doesNotContain("-f docker-compose.yml")
			.doesNotContain("OLD_IMAGE_ID", "rollback()");
	}

	@Test
	@DisplayName("동기화 대상은 reviewed asset으로 닫고 서버 secret과 생성 데이터는 건드리지 않는다")
	void preservesServerOwnedDeploymentState() throws IOException {
		String script = read("scripts/sync-oci-deployment-assets.sh");
		List<String> managedAssetLines = script.lines()
			.map(String::trim)
			.toList();

		assertThat(script)
			.contains("docker-compose.oci.yml")
			.contains("core/core-api/src/main/resources/db/migration")
			.contains("docker/debezium")
			.contains("docker/elasticsearch")
			.contains("docker/kafka")
			.contains("docker/mysql/init")
			.contains("docker/logstash")
			.contains("monitoring")
			.contains("docker/nginx")
			.contains("scripts")
			.contains("--delete");
		assertThat(managedAssetLines)
			.doesNotContain(".env.oci", "logs", "certbot-certs", "certbot-www");
	}

	@Test
	@DisplayName("동기화 실행은 managed asset drift만 지우고 서버 소유 파일을 보존한다")
	void synchronizesOnlyManagedDeploymentAssets() throws Exception {
		Path source = tempDir.resolve("source");
		Path target = tempDir.resolve("target");
		Files.createDirectories(source);
		Files.createDirectories(target);
		Files.writeString(source.resolve("docker-compose.oci.yml"), "services: {}\n");
		for (String directory : List.of(
			"core/core-api/src/main/resources/db/migration",
			"docker/debezium",
			"docker/elasticsearch",
			"docker/kafka",
			"docker/mysql/init",
			"docker/logstash",
			"monitoring",
			"docker/nginx")) {
			Path assetDirectory = source.resolve(directory);
			Files.createDirectories(assetDirectory);
			Files.writeString(assetDirectory.resolve("reviewed"), directory);
		}
		Files.createDirectories(source.resolve("scripts/tools"));
		for (String script : DEPLOYMENT_SCRIPTS) {
			Files.writeString(source.resolve("scripts/" + script), script);
		}
		Files.writeString(source.resolve("scripts/local-tool.py"), "local tool\n");
		Files.writeString(source.resolve("scripts/tools/helper.py"), "local helper\n");
		Files.writeString(source.resolve("scripts/README.md"), "guide\n");

		Files.writeString(target.resolve(".env.oci"), "SERVER_SECRET=preserve\n");
		Files.createDirectories(target.resolve("logs"));
		Files.writeString(target.resolve("logs/app.log"), "preserve\n");
		Files.createDirectories(target.resolve("generated-certs"));
		Files.writeString(target.resolve("generated-certs/cert.pem"), "preserve\n");
		Files.createDirectories(target.resolve("scripts"));
		Files.writeString(target.resolve("scripts/stale"), "delete\n");
		Files.writeString(target.resolve("scripts/local-tool.py"), "old local tool\n");

		Process process = new ProcessBuilder(
			"/bin/sh",
			Path.of("scripts/sync-oci-deployment-assets.sh").toAbsolutePath().toString(),
			source.toString(),
			target.toString()).redirectErrorStream(true).start();
		boolean completed = process.waitFor(5, TimeUnit.SECONDS);
		if (!completed) {
			process.descendants().forEach(ProcessHandle::destroyForcibly);
			process.destroyForcibly();
			process.waitFor(1, TimeUnit.SECONDS);
		}
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

		assertThat(completed).withFailMessage(output).isTrue();
		assertThat(process.exitValue()).withFailMessage(output).isZero();
		for (String script : DEPLOYMENT_SCRIPTS) {
			assertThat(target.resolve("scripts/" + script)).hasContent(script);
		}
		try (var scripts = Files.list(target.resolve("scripts"))) {
			assertThat(scripts.map(path -> path.getFileName().toString()).toList())
				.containsExactlyInAnyOrderElementsOf(DEPLOYMENT_SCRIPTS);
		}
		assertThat(target.resolve("docker/debezium/reviewed")).hasContent("docker/debezium");
		assertThat(target.resolve("docker/elasticsearch/reviewed")).hasContent("docker/elasticsearch");
		assertThat(target.resolve("docker/logstash/reviewed")).hasContent("docker/logstash");
		assertThat(target.resolve("docker/nginx/reviewed")).hasContent("docker/nginx");
		assertThat(target.resolve("scripts/stale")).doesNotExist();
		assertThat(target.resolve(".env.oci")).hasContent("SERVER_SECRET=preserve");
		assertThat(target.resolve("logs/app.log")).hasContent("preserve");
		assertThat(target.resolve("generated-certs/cert.pem")).hasContent("preserve");
	}

	@Test
	@DisplayName("필수 배포 입력이 빠졌으면 기존 자산을 일부만 덮어쓰지 않는다")
	void validatesAllAssetsBeforeSynchronizing() throws Exception {
		Path source = Files.createDirectory(tempDir.resolve("incomplete-source"));
		Path target = Files.createDirectory(tempDir.resolve("existing-target"));
		Files.writeString(source.resolve("docker-compose.oci.yml"), "new\n");
		Files.writeString(target.resolve("docker-compose.oci.yml"), "existing\n");
		Process process = new ProcessBuilder(
			"/bin/sh", Path.of("scripts/sync-oci-deployment-assets.sh").toAbsolutePath().toString(),
			source.toString(), target.toString()).redirectErrorStream(true).start();
		assertThat(process.waitFor(5, TimeUnit.SECONDS)).isTrue();
		assertThat(process.exitValue()).isNotZero();
		assertThat(target.resolve("docker-compose.oci.yml")).hasContent("existing\n");
	}

	@Test
	@DisplayName("nginx는 이미지 업로드 두 경로만 본문을 21m까지, 나머지는 2m까지 받고 X-Real-IP를 접속 주소로 덮어쓴다")
	void limitsRequestBodiesByPathAndOverwritesRealIp() throws IOException {
		String site = read("docker/nginx/conf.d/default.conf");
		String apiLocation = site.substring(site.indexOf("    location / {", site.indexOf("listen 443 ssl;")));

		assertThat(apiLocation)
			.contains("proxy_set_header X-Real-IP $remote_addr;")
			.containsPattern("(?m)^        client_max_body_size 2m;$")
			.containsPattern("location ~ \\^/api/v1/\\(accommodations\\|reviews\\)/\\[\\^/\\]\\+/images\\$ \\{\\s+"
				+ "client_max_body_size 21m;\\s+proxy_pass http://app;\\s");
		assertThat(read("docker/nginx/nginx.conf")).doesNotContain("client_max_body_size");
	}

	@Test
	@DisplayName("nginx가 앱 전에 거절한 요청은 내부 오류 위치에서 앱 공통 봉투와 같은 JSON으로 답하고 앱 응답은 가로채지 않는다")
	void answersNginxRejectionsWithTheApiEnvelope() throws IOException {
		String site = read("docker/nginx/conf.d/default.conf");
		String apiServer = site.substring(site.indexOf("listen 443 ssl;"));
		JsonMapper mapper = JsonMapper.builderWithJackson2Defaults()
			.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
		// nginx 오류 상태 → 응답 상태와 ErrorType, 494(헤더 크기 초과)는 400으로 답함
		// 405만 named location, 나머지는 내부 URI 위치
		// nginx가 스스로 만든 5xx(앱이 내려간 502, 읽기 시간 초과 504 등)도 C003, 앱이 보낸 5xx는 그대로 통과
		Map<Integer, Map.Entry<Integer, ErrorType>> errorPages = Map.ofEntries(
			Map.entry(400, Map.entry(400, ErrorType.INVALID_TYPE_VALUE)),
			Map.entry(494, Map.entry(400, ErrorType.INVALID_INPUT_VALUE)),
			Map.entry(404, Map.entry(404, ErrorType.RESOURCE_NOT_FOUND)),
			Map.entry(413, Map.entry(413, ErrorType.REQUEST_BODY_TOO_LARGE)),
			Map.entry(414, Map.entry(414, ErrorType.INVALID_INPUT_VALUE)),
			Map.entry(500, Map.entry(500, ErrorType.INTERNAL_SERVER_ERROR)),
			Map.entry(501, Map.entry(501, ErrorType.INTERNAL_SERVER_ERROR)),
			Map.entry(502, Map.entry(502, ErrorType.INTERNAL_SERVER_ERROR)),
			Map.entry(503, Map.entry(503, ErrorType.INTERNAL_SERVER_ERROR)),
			Map.entry(504, Map.entry(504, ErrorType.INTERNAL_SERVER_ERROR)),
			Map.entry(505, Map.entry(505, ErrorType.INTERNAL_SERVER_ERROR)));

		assertThat(errorPages).allSatisfy((nginxStatus, response) -> {
			String uri = "/__errors/" + nginxStatus + ".json";
			assertThat(apiServer)
				.containsPattern("(?m)^    error_page " + nginxStatus + " " + Pattern.quote(uri) + ";$");
			// HTTP/2는 넘친 본문을 버리지 않아 오류 위치에서 본문 크기를 다시 보면 기본 413 HTML이 나감
			assertThat(apiServer).contains("    location = " + uri + " {\n"
				+ "        internal;\n"
				+ "        client_max_body_size 0;\n"
				+ "        default_type application/json;\n"
				+ "        return " + response.getKey() + " '"
				+ mapper.writeValueAsString(ApiResponse.error(response.getValue())) + "';\n"
				+ "    }");
		});
		// TRACE는 경로를 읽은 뒤 거절돼 named location으로 보내면 원래 메서드와 경로가 접근 로그에 남음
		// named location은 원래 경로의 확장자를 그대로 가져가 types를 비워야 default_type(JSON)이 쓰임
		assertThat(apiServer).containsPattern("(?m)^    error_page 405 @method_not_allowed;$")
			.contains("    location @method_not_allowed {\n"
				+ "        types { }\n"
				+ "        client_max_body_size 0;\n"
				+ "        default_type application/json;\n"
				+ "        return 405 '" + mapper.writeValueAsString(ApiResponse.error(ErrorType.METHOD_NOT_ALLOWED))
				+ "';\n"
				+ "    }")
			.doesNotContain("/__errors/405.json");
		assertThat(Pattern.compile("(?m)^    error_page ").matcher(apiServer).results())
			.hasSize(errorPages.size() + 1);
		// 이미지 업로드 두 경로의 413은 앱 multipart 한도와 같은 I009
		// error_page를 정의한 location은 바깥 error_page를 물려받지 않아 server의 나머지 오류 응답을 모두 다시 적음
		String uploadLocation = apiServer.substring(apiServer.indexOf("location ~ ^/api/v1/(accommodations|reviews)"),
			apiServer.indexOf("\n        }", apiServer.indexOf("location ~ ^/api/v1/(accommodations|reviews)")));
		List<String> serverErrorPages = Pattern.compile("(?m)^    (error_page .*;)$").matcher(apiServer).results()
			.map(match -> match.group(1))
			.toList();
		List<String> uploadErrorPages = Pattern.compile("(?m)^            (error_page .*;)$").matcher(uploadLocation)
			.results()
			.map(match -> match.group(1))
			.toList();
		assertThat(uploadErrorPages).containsExactlyElementsOf(serverErrorPages.stream()
			.map(line -> line.equals("error_page 413 /__errors/413.json;")
				? "error_page 413 /__errors/413-upload.json;" : line)
			.toList());
		assertThat(apiServer).contains("    location = /__errors/413-upload.json {\n"
			+ "        internal;\n"
			+ "        client_max_body_size 0;\n"
			+ "        default_type application/json;\n"
			+ "        return 413 '" + mapper.writeValueAsString(ApiResponse.error(ErrorType.UPLOAD_SIZE_EXCEEDED))
			+ "';\n"
			+ "    }");
		// 주석이 아닌 지시어만 검사, 켜면 앱이 보낸 400·413 같은 응답까지 nginx 본문으로 바뀜
		assertThat(site).doesNotContainPattern("(?m)^\\s*proxy_intercept_errors");
	}

	@Test
	@DisplayName("nginx 접근 로그는 요청 줄 대신 결제 키 조회 경로의 키를 가린 URI를 남기고 오류 위치로 내부 이동해도 원래 메서드와 가린 요청 대상을 남긴다")
	void masksPaymentKeysInNginxAccessLog() throws IOException {
		String nginx = read("docker/nginx/nginx.conf");
		String logFormat = nginx.substring(nginx.indexOf("log_format"),
			nginx.indexOf(";", nginx.indexOf("log_format")));

		assertThat(logFormat)
			.contains("\"$access_log_method $access_log_target $server_protocol\"")
			.doesNotContain("$request\"", "$request_uri", "$uri");
		// 담아 둔 값이 없으면 기록할 때의 메서드와 가린 요청 대상
		assertThat(nginx)
			.contains("map $request_method $access_log_method {\n        default $request_method;\n    }")
			.contains(
				"map $masked_request_target $access_log_target {\n        default $masked_request_target;\n    }");
		// 443 서버는 오류 위치로 내부 이동하기 전의 값을 담고, 이동 뒤 다시 도는 단계에서는 덮어쓰지 않음
		String site = read("docker/nginx/conf.d/default.conf");
		assertThat(site.substring(site.indexOf("listen 443 ssl;"))).contains("    if ($uri !~ \"^/__errors/\") {\n"
			+ "        set $access_log_method $request_method;\n"
			+ "        set $access_log_target $masked_request_target;\n"
			+ "    }");
		// 값의 {masked}·{paymentKey}에도 }가 있어 블록 끝은 줄 머리의 닫는 괄호로 자름
		String uriMap = nginx.substring(nginx.indexOf("map $uri $masked_uri {"),
			nginx.indexOf("\n    }", nginx.indexOf("map $uri $masked_uri {")));
		// 적힌 순서대로 처음 맞는 항목을 쓰므로 세미콜론 → 고정 경로 → 결제 키 → payments 포함 순서
		assertThat(uriMap).containsSubsequence(
			"\"~;\" \"/{masked}\";",
			"\"~^/api/v1/payments/(?:confirm|orders/[^/]+)$\" $uri;",
			"\"~^/api/v1/payments/[^/]+(/?)$\" \"/api/v1/payments/{paymentKey}$1\";",
			"\"~*payments\" \"/{masked}\";");
		// 실제 접근 로그가 가림 형식(main)을 씀, combined 등 다른 형식은 원래 요청 줄($request)을 남김
		assertThat(nginx).containsPattern("(?m)^    access_log  /var/log/nginx/access\\.log  main;$");
		for (String config : List.of("docker/nginx/nginx.conf", "docker/nginx/conf.d/default.conf",
			"docker/nginx/conf.d/default.conf.init")) {
			Matcher accessLog = Pattern.compile("(?m)^\\s*access_log\\s+([^;]*);").matcher(read(config));
			while (accessLog.find()) {
				assertThat(accessLog.group(1).trim()).as(config).matches("off|\\S+\\s+main");
			}
		}
		String targetMap = nginx.substring(nginx.indexOf("map $is_args $masked_request_target {"),
			nginx.indexOf("\n    }", nginx.indexOf("map $is_args $masked_request_target {")));
		assertThat(targetMap).containsSubsequence("\"\"      $masked_uri;", "default $masked_uri?$args;");
	}

	@Test
	@DisplayName("앱 이미지는 compose 헬스 검사가 부르는 명령을 직접 설치한다")
	void installsHealthCheckCommandInAppImage() throws IOException {
		String app = serviceBlock(read("docker-compose.oci.yml"), "app");
		Matcher healthCheck = Pattern.compile("(?m)^    healthcheck:\\n      test: \\[\"CMD\", \"([^\"]+)\"")
			.matcher(app);
		assertThat(healthCheck.find()).as("app healthcheck runs an exec-form command").isTrue();
		// 주석 줄을 빼고 줄 연속을 합쳐 실제 RUN 명령만 확인
		String instructions = read("docker/app/Dockerfile").lines()
			.filter(line -> !line.stripLeading().startsWith("#"))
			.collect(Collectors.joining("\n"))
			.replaceAll("\\\\\\n\\s*", " ");

		// 베이스 이미지를 올리면 wget 같은 도구가 빠질 수 있어(Temurin 25) 이미지에 직접 설치
		assertThat(instructions).containsPattern(
			"(?m)^RUN .*apt-get install -y --no-install-recommends [^&]*\\b" + Pattern.quote(healthCheck.group(1))
				+ "\\b");
	}

	// 보관 AWS 이미지 발행 검사(image-publication-test.sh)가 지키던 운영 Dockerfile 계약을 은퇴 때 옮김
	// 대상은 CD와 OCI compose가 빌드하는 Dockerfile, 베이스 이미지의 저장소도 고정
	@Test
	@DisplayName("운영 Dockerfile은 정한 저장소의 베이스 이미지를 첫 FROM 앞의 다이제스트 기본값 ARG로 고정한다")
	void pinsEveryDeployedBaseImageByDigest() throws IOException {
		Map<String, Map<String, String>> baseImages = Map.of(
			"docker/app/Dockerfile", Map.of("APP_BASE_IMAGE", "docker.io/library/eclipse-temurin"),
			"docker/debezium/Dockerfile", Map.of(
				"ALPINE_IMAGE", "docker.io/library/alpine",
				"KAFKA_BASE_IMAGE", "docker.io/apache/kafka"),
			"docker/elasticsearch/Dockerfile", Map.of("ELASTICSEARCH_BASE_IMAGE", "docker.io/library/elasticsearch"));

		for (Map.Entry<String, Map<String, String>> dockerfile : baseImages.entrySet()) {
			List<String> lines = read(dockerfile.getKey()).lines().toList();
			int firstFrom = IntStream.range(0, lines.size())
				.filter(index -> lines.get(index).startsWith("FROM "))
				.findFirst()
				.orElseThrow();
			List<String> fromImages = lines.stream()
				.filter(line -> line.startsWith("FROM "))
				.map(line -> line.split("\\s+")[1])
				.toList();

			assertThat(fromImages).as("%s FROM uses only its pinned ARGs", dockerfile.getKey())
				.containsExactlyInAnyOrderElementsOf(
					dockerfile.getValue().keySet().stream().map(argument -> "${" + argument + "}").toList());
			for (Map.Entry<String, String> base : dockerfile.getValue().entrySet()) {
				assertThat(lines.subList(0, firstFrom))
					.as("%s declares %s before the first FROM", dockerfile.getKey(), base.getKey())
					.anySatisfy(line -> assertThat(line).matches(
						"ARG " + base.getKey() + "=" + Pattern.quote(base.getValue()) + "@sha256:[0-9a-f]{64}"));
			}
		}
	}

	@Test
	@DisplayName("앱 이미지는 테스트한 airbob.jar만 빌드 문맥에 넣어 복사하고 Debezium은 받은 플러그인을 해시로 검증한다")
	void copiesOnlyTheTestedJarIntoTheAppImage() throws IOException {
		assertThat(read("docker/app/Dockerfile"))
			.contains("COPY build/libs/airbob.jar app.jar")
			.doesNotContainPattern("COPY\\s+build/libs/\\*\\.jar");
		assertThat(read("docker/app/Dockerfile.dockerignore"))
			.contains("!build/libs/airbob.jar")
			.doesNotContainPattern("connector|\\.env|\\.git");
		assertThat(read("docker/debezium/Dockerfile.dockerignore"))
			.contains("!connect-distributed.properties")
			.doesNotContainPattern("connector-(local|oci)\\.json");
		// 압축을 풀기 전에 Debezium 플러그인 자체를 선언한 해시로 검증
		String debezium = read("docker/debezium/Dockerfile");
		int verify = debezium.indexOf("\"${DEBEZIUM_SHA256}\" /downloads/debezium.tar.gz | sha256sum -c -");
		assertThat(verify).as("Debezium plugin download is verified by DEBEZIUM_SHA256").isNotNegative();
		// Dockerfile의 ARG는 빌드 단계마다 따로라 검증 명령과 같은 단계(직전 FROM 뒤)에 선언돼야 함
		String verifyingStage = debezium.substring(debezium.lastIndexOf("\nFROM ", verify), verify);
		assertThat(verifyingStage).containsPattern("(?m)^ARG DEBEZIUM_SHA256=[0-9a-f]{64}$");
		assertThat(debezium.indexOf("tar -xzf /downloads/debezium.tar.gz")).isGreaterThan(verify);
	}

	@Test
	@DisplayName("OCI 배포는 config와 메시징 bootstrap을 앱보다 먼저 검증한다")
	void gatesAppOnExplicitMessagingBootstrap() throws IOException {
		String script = read("scripts/deploy-oci.sh");

		assertThat(script)
			.contains("--env-file \"$ENV_FILE\" -f \"$COMPOSE_FILE\"")
			.contains("COMPOSE_FILE=\"${COMPOSE_FILE:-$DEPLOY_DIR/docker-compose.oci.yml}\"")
			.contains("compose config --quiet")
			.contains("compose stop nginx app")
			.contains("compose run --rm --no-deps reservation-inventory-cutover-preflight")
			.contains("compose run --rm --no-deps kafka-topic-init")
			.contains("compose run --rm --no-deps flyway-migrate")
			.contains("compose up -d --no-deps --force-recreate debezium")
			.contains("compose run --rm --no-deps debezium-connector-init")
			.contains("debezium-connector-monitor")
			.contains("compose up -d --no-deps --force-recreate --pull never app")
			.doesNotContain("OLD_IMAGE_ID", "rollback()", "Rolling back", "docker image tag \"$OLD");

		int admissionBoundary = script.indexOf("if ! compose stop nginx app");
		assertThat(script.indexOf("compose config --quiet"))
			.isLessThan(admissionBoundary);
		assertThat(admissionBoundary)
			.isLessThan(script.indexOf("compose run --rm --no-deps reservation-inventory-cutover-preflight"));
		assertThat(script.indexOf("compose run --rm --no-deps reservation-inventory-cutover-preflight"))
			.isLessThan(script.indexOf("compose run --rm --no-deps kafka-topic-init"));
		assertThat(script.indexOf("compose run --rm --no-deps kafka-topic-init"))
			.isLessThan(script.indexOf("compose run --rm --no-deps flyway-migrate"));
		assertThat(script.indexOf("compose run --rm --no-deps flyway-migrate"))
			.isLessThan(script.indexOf("compose run --rm --no-deps debezium-connector-init"));
		assertThat(script.indexOf("compose run --rm --no-deps debezium-connector-init"))
			.isLessThan(script.indexOf("compose up -d --no-deps --force-recreate --pull never app"));
	}

	@Test
	@DisplayName("V25 컷오버 이후 실패는 ingress를 닫고 현재 inventory binary의 roll-forward만 허용한다")
	void stopsAdmissionAcrossIrreversibleMigrationBoundary() throws IOException {
		String script = read("scripts/deploy-oci.sh");

		assertThat(script)
			.contains("compose stop nginx app")
			.contains("Reservation inventory cutover preflight failed before Flyway; no migration was attempted")
			.contains("No automatic V24 restart was attempted")
			.contains("current binary that understands the V25 cutover, V26 inventory, and V27 index")
			.contains("No pre-V25 binary rollback was attempted")
			.doesNotContain("Rolling back to image");
	}

	@Test
	@DisplayName("OCI 인프라 이미지 빌드 실패는 기존 app과 ingress를 중지하지 않는다")
	void leavesApplicationRunningWhenInfrastructureBuildFails() throws Exception {
		DeploymentAttempt attempt = failDeploymentAt("build --pull elasticsearch debezium");

		assertThat(attempt.exitCode()).isNotZero();
		assertThat(attempt.commands())
			.contains("APP_IMAGE=ghcr.io/eeoos/airbob:reviewed-sha")
			.contains("pull ghcr.io/eeoos/airbob:reviewed-sha")
			.contains("build --pull elasticsearch debezium")
			.doesNotContain("stop nginx app", "up -d", "image tag");
	}

	@Test
	@DisplayName("선택한 SHA의 app 이미지가 있으면 registry 재인증 없이 해당 이미지를 재사용한다")
	void reusesCachedShaImageWithoutRegistryCredentials() throws Exception {
		DeploymentAttempt attempt = failDeploymentAt("build --pull elasticsearch debezium", true);

		assertThat(attempt.exitCode()).isNotZero();
		assertThat(attempt.commands())
			.contains("image inspect ghcr.io/eeoos/airbob:reviewed-sha")
			.contains("build --pull elasticsearch debezium")
			.doesNotContain("pull ghcr.io/eeoos/airbob", "image tag", "stop nginx app");
	}

	@Test
	@DisplayName("CI가 게시한 digest를 tag나 이전 환경값보다 우선해서 배포한다")
	void deploysTheExactPublishedDigest() throws Exception {
		String digest = "sha256:" + "a".repeat(64);
		DeploymentAttempt attempt = failDeploymentAt("build --pull elasticsearch debezium", false, digest);

		assertThat(attempt.commands()).contains("APP_IMAGE=ghcr.io/eeoos/airbob@" + digest)
			.contains("pull ghcr.io/eeoos/airbob@" + digest)
			.doesNotContain("airbob:reviewed-sha", "stale-image:latest");
	}

	@Test
	@DisplayName("잘못된 digest는 기존 컨테이너를 건드리기 전에 거부한다")
	void rejectsInvalidImageDigestBeforeDocker() throws Exception {
		DeploymentAttempt attempt = failDeploymentAt("build", false, "sha256:not-a-digest");

		assertThat(attempt.exitCode()).isNotZero();
		assertThat(attempt.commands()).isEmpty();
		assertThat(attempt.output()).contains("IMAGE_DIGEST must be a sha256 digest");
	}

	@Test
	@DisplayName("인프라 기동 실패는 Flyway 실행 전 실패로 보고하고 migration을 실행하지 않는다")
	void reportsInfrastructureFailureBeforeMigration() throws Exception {
		DeploymentAttempt attempt = failDeploymentAt("up -d --wait --wait-timeout 240");

		assertThat(attempt.exitCode()).isNotZero();
		assertThat(attempt.commands().indexOf("build --pull elasticsearch debezium"))
			.isLessThan(attempt.commands().indexOf("stop nginx app"));
		assertThat(attempt.commands())
			.doesNotContain("run --rm --no-deps flyway-migrate", "--force-recreate --pull never app");
		assertThat(attempt.output())
			.contains("Infrastructure startup failed before Flyway; no migration was attempted")
			.doesNotContain("crossed the Flyway/app-start boundary");
	}

	@Test
	@DisplayName("Flyway 이후 connector bootstrap 실패도 ingress와 app을 닫은 채 roll-forward를 요구한다")
	void keepsAdmissionClosedWhenConnectorBootstrapFailsAfterMigration() throws Exception {
		Path deployment = tempDir.resolve("deployment");
		Files.createDirectories(deployment);
		Files.writeString(deployment.resolve(".env.oci"), "DB_ROOT_PASSWORD=test\n");
		Files.writeString(deployment.resolve("docker-compose.oci.yml"), "services: {}\n");
		Path dockerLog = tempDir.resolve("docker.log");
		Path fakeDocker = tempDir.resolve("docker");
		Files.writeString(fakeDocker, """
			#!/bin/sh
			printf '%s\n' "$*" >> "$FAKE_DOCKER_LOG"
			case "$*" in
			  *"up -d --no-deps --force-recreate debezium"*) exit 42 ;;
			esac
			exit 0
			""");
		assertThat(fakeDocker.toFile().setExecutable(true)).isTrue();

		ProcessBuilder processBuilder = new ProcessBuilder(
			"/bin/sh",
			Path.of("scripts/deploy-oci.sh").toAbsolutePath().toString()).redirectErrorStream(true);
		processBuilder.environment().put("DEPLOY_DIR", deployment.toString());
		processBuilder.environment().put("DOCKER_BIN", fakeDocker.toString());
		processBuilder.environment().put("IMAGE_TAG", "reviewed-sha");
		processBuilder.environment().put("FAKE_DOCKER_LOG", dockerLog.toString());
		Process process = processBuilder.start();
		boolean completed = process.waitFor(5, TimeUnit.SECONDS);
		if (!completed) {
			process.destroyForcibly();
			process.waitFor(1, TimeUnit.SECONDS);
		}
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		String commands = Files.readString(dockerLog);

		assertThat(completed).withFailMessage(output).isTrue();
		assertThat(process.exitValue()).isNotZero();
		assertThat(commands)
			.contains("run --rm --no-deps flyway-migrate")
			.contains("up -d --no-deps --force-recreate debezium");
		assertThat(commands.lastIndexOf("stop nginx app"))
			.isGreaterThan(commands.indexOf("up -d --no-deps --force-recreate debezium"));
		assertThat(commands).doesNotContain("--force-recreate --pull never app");
		assertThat(output)
			.contains("current binary that understands the V25 cutover, V26 inventory, and V27 index")
			.contains("schema after every bundled migration")
			.contains("from V34 on it must not contain the removed settlement and statistics entities");
	}

	@Test
	@DisplayName("실행 중인 app의 bootstrap health가 unhealthy여도 전체 readiness 기한 동안 회복을 기다린다")
	void waitsForRunningApplicationToRecoverFromUnhealthyReadiness() throws Exception {
		Path deployment = tempDir.resolve("readiness-deployment");
		Path fakeBin = tempDir.resolve("readiness-bin");
		Files.createDirectories(deployment);
		Files.createDirectories(fakeBin);
		Files.writeString(deployment.resolve(".env.oci"), "DB_ROOT_PASSWORD=test\n");
		Files.writeString(deployment.resolve("docker-compose.oci.yml"), "services: {}\n");
		Path dockerLog = tempDir.resolve("readiness-docker.log");
		Path appInspectCount = tempDir.resolve("app-inspect-count");
		Path fakeDocker = fakeBin.resolve("docker");
		Files.writeString(fakeDocker, """
			#!/bin/sh
			printf '%s\n' "$*" >> "$FAKE_DOCKER_LOG"
			case "$*" in
			  *"airbob-debezium-connector-monitor"*) printf '%s\n' 'running|healthy' ;;
			  *"inspect "*" debezium"*) printf '%s\n' 'running|healthy' ;;
			  *"airbob-app"*)
			    count=0
			    if [ -r "$FAKE_APP_INSPECT_COUNT" ]; then
			      count=$(sed -n '1p' "$FAKE_APP_INSPECT_COUNT")
			    fi
			    count=$((count + 1))
			    printf '%s\n' "$count" > "$FAKE_APP_INSPECT_COUNT"
			    if [ "$count" -lt 3 ]; then
			      printf '%s\n' 'running|unhealthy'
			    else
			      printf '%s\n' 'running|healthy'
			    fi
			    ;;
			  *"inspect "*" nginx"*) printf '%s\n' 'running' ;;
			esac
			exit 0
			""");
		Path fakeSleep = fakeBin.resolve("sleep");
		Files.writeString(fakeSleep, "#!/bin/sh\nexit 0\n");
		assertThat(fakeDocker.toFile().setExecutable(true)).isTrue();
		assertThat(fakeSleep.toFile().setExecutable(true)).isTrue();

		ProcessBuilder processBuilder = new ProcessBuilder(
			"/bin/sh",
			Path.of("scripts/deploy-oci.sh").toAbsolutePath().toString()).redirectErrorStream(true);
		processBuilder.environment().put("DEPLOY_DIR", deployment.toString());
		processBuilder.environment().put("DOCKER_BIN", fakeDocker.toString());
		processBuilder.environment().put("IMAGE_TAG", "reviewed-sha");
		processBuilder.environment().put("FAKE_DOCKER_LOG", dockerLog.toString());
		processBuilder.environment().put("FAKE_APP_INSPECT_COUNT", appInspectCount.toString());
		processBuilder.environment().put("HEALTH_ATTEMPTS", "5");
		processBuilder.environment().put("HEALTH_DELAY_SECONDS", "1");
		processBuilder.environment().put(
			"PATH", fakeBin + ":" + processBuilder.environment().get("PATH"));

		Process process = processBuilder.start();
		boolean completed = process.waitFor(5, TimeUnit.SECONDS);
		if (!completed) {
			process.destroyForcibly();
			process.waitFor(1, TimeUnit.SECONDS);
		}
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

		assertThat(completed).withFailMessage(output).isTrue();
		assertThat(process.exitValue()).withFailMessage(output).isZero();
		assertThat(Files.readString(appInspectCount).trim()).isEqualTo("3");
		assertThat(output)
			.contains("application health: state=running, probe=unhealthy")
			.contains("application health: state=running, probe=healthy")
			.contains("OCI deployment is healthy");
		assertThat(Files.readString(dockerLog))
			.contains("up -d --no-deps --force-recreate nginx");
	}

	@Test
	@DisplayName("health 대기는 unhealthy 자체가 아니라 exited 또는 dead container만 즉시 실패한다")
	void treatsOnlyTerminalContainerStatesAsImmediateHealthFailure() throws IOException {
		String script = read("scripts/deploy-oci.sh");

		assertThat(script)
			.contains("exited|dead) return 1")
			.contains("case \"$container_health\" in")
			.doesNotContain("unhealthy|exited|dead");
	}

	@Test
	@DisplayName("OCI compose는 app과 connector보다 먼저 동일 버전 Flyway migration을 실행한다")
	void migratesSchemaBeforeRegisteringConnector() throws IOException {
		String compose = read("docker-compose.oci.yml");
		String migration = serviceBlock(compose, "flyway-migrate");
		String inventoryPreflight = serviceBlock(compose, "reservation-inventory-cutover-preflight");
		String connectorInit = serviceBlock(compose, "debezium-connector-init");

		assertThat(imageOf(migration)).isEqualTo("flyway/flyway:" + applicationFlywayVersion());
		assertThat(migration)
			.contains("./core/core-api/src/main/resources/db/migration:/flyway/sql:ro")
			.contains("FLYWAY_BASELINE_ON_MIGRATE: \"true\"")
			.contains("condition: service_healthy")
			.contains("restart: \"no\"");
		assertThat(inventoryPreflight)
			.contains("mysql:8.4.11")
			.contains("./scripts/preflight-reservation-inventory-cutover.sh:/preflight.sh:ro")
			.contains("entrypoint: [\"/bin/sh\", \"/preflight.sh\"]")
			.contains("restart: \"no\"");
		assertThat(connectorInit)
			.contains("flyway-migrate:")
			.contains("condition: service_completed_successfully");
	}

	@Test
	@DisplayName("V25 preflight는 이전 writer 정지 뒤 기존 예약이 있으면 Flyway 전에 거부한다")
	void rejectsNonEmptyReservationInventoryCutover() throws Exception {
		Path fakeBin = tempDir.resolve("preflight-bin");
		Files.createDirectories(fakeBin);
		Path fakeMysql = fakeBin.resolve("mysql");
		Files.writeString(fakeMysql, """
			#!/bin/sh
			printf '%s\n' "$*" >> "${FAKE_MYSQL_LOG:?}"
			case "$*" in
			  *"TABLE_NAME = 'accommodation_inventory_day'"*) printf '%s\n' "${FAKE_INVENTORY_TABLE_COUNT:?}" ;;
			  *"TABLE_NAME = 'reservation'"*) printf '%s\n' 1 ;;
			  *"SELECT COUNT(*) FROM reservation"*) printf '%s\n' "${FAKE_RESERVATION_COUNT:?}" ;;
			  *"TABLE_NAME = 'accommodation'"*"TABLE_TYPE = 'BASE TABLE'"*) printf '%s\n' 1 ;;
			  *"COLUMN_NAME = 'time_zone_id'"*) printf '%s\n' 1 ;;
			  *"FROM accommodation"*) printf '%s\n' 0 ;;
			  *) exit 91 ;;
			esac
			""");
		assertThat(fakeMysql.toFile().setExecutable(true)).isTrue();

		ProcessBuilder processBuilder = new ProcessBuilder(
			"/bin/sh",
			Path.of("scripts/preflight-reservation-inventory-cutover.sh").toAbsolutePath().toString())
			.redirectErrorStream(true);
		processBuilder.environment().put("PATH", fakeBin + ":" + System.getenv("PATH"));
		processBuilder.environment().put("MYSQL_USER", "airbob");
		processBuilder.environment().put("MYSQL_PASSWORD", "not-logged-test-password");
		processBuilder.environment().put("FAKE_MYSQL_LOG", tempDir.resolve("preflight-reject.log").toString());
		processBuilder.environment().put("FAKE_INVENTORY_TABLE_COUNT", "0");
		processBuilder.environment().put("FAKE_RESERVATION_COUNT", "1");

		Process process = processBuilder.start();
		assertThat(process.waitFor(5, TimeUnit.SECONDS)).isTrue();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

		assertThat(process.exitValue()).isNotZero();
		assertThat(output)
			.contains("reservation must contain zero rows before V25")
			.doesNotContain("not-logged-test-password");
	}

	@Test
	@DisplayName("V26 inventory가 이미 있으면 정상 예약을 보존하고 timezone 검사만 계속한다")
	void permitsSubsequentDeploymentsWithReservations() throws Exception {
		Path fakeBin = tempDir.resolve("post-cutover-bin");
		Files.createDirectories(fakeBin);
		Path mysqlLog = tempDir.resolve("post-cutover-mysql.log");
		Path fakeMysql = fakeBin.resolve("mysql");
		Files.writeString(fakeMysql, """
			#!/bin/sh
			printf '%s\n' "$*" >> "${FAKE_MYSQL_LOG:?}"
			case "$*" in
			  *"TABLE_NAME = 'accommodation_inventory_day'"*) printf '%s\n' 1 ;;
			  *"TABLE_NAME = 'reservation'"*) printf '%s\n' 1 ;;
			  *"SELECT COUNT(*) FROM reservation"*) printf '%s\n' 8 ;;
			  *"TABLE_NAME = 'accommodation'"*"TABLE_TYPE = 'BASE TABLE'"*) printf '%s\n' 1 ;;
			  *"COLUMN_NAME = 'time_zone_id'"*) printf '%s\n' 1 ;;
			  *"FROM accommodation"*) printf '%s\n' 0 ;;
			  *) exit 91 ;;
			esac
			""");
		assertThat(fakeMysql.toFile().setExecutable(true)).isTrue();

		ProcessBuilder processBuilder = new ProcessBuilder(
			"/bin/sh",
			Path.of("scripts/preflight-reservation-inventory-cutover.sh").toAbsolutePath().toString())
			.redirectErrorStream(true);
		processBuilder.environment().put("PATH", fakeBin + ":" + System.getenv("PATH"));
		processBuilder.environment().put("MYSQL_USER", "airbob");
		processBuilder.environment().put("MYSQL_PASSWORD", "not-logged-test-password");
		processBuilder.environment().put("FAKE_MYSQL_LOG", mysqlLog.toString());

		Process process = processBuilder.start();
		assertThat(process.waitFor(5, TimeUnit.SECONDS)).isTrue();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

		assertThat(process.exitValue()).withFailMessage(output).isZero();
		assertThat(output).contains("reservation inventory cutover preflight passed");
		assertThat(Files.readString(mysqlLog))
			.contains("TABLE_NAME = 'accommodation_inventory_day'")
			.doesNotContain("SELECT COUNT(*) FROM reservation;");
	}

	@Test
	@DisplayName("timezone preflight는 CET 같은 유효한 single-segment ZoneId 형식을 허용한다")
	void acceptsPlausibleSingleSegmentZoneIdsBeforeJavaValidation() throws IOException {
		String plausibleZoneIdPattern = "time_zone_id NOT REGEXP '^[A-Za-z][A-Za-z0-9._+-]*(/[A-Za-z0-9._+-]+)*$'";

		assertThat(read("scripts/preflight-reservation-inventory-cutover.sh"))
			.contains(plausibleZoneIdPattern)
			.doesNotContain("|UTC|GMT");
	}

	@Test
	@DisplayName("OCI compose는 connector 상태 monitor를 bootstrap gate이자 지속 health 신호로 둔다")
	void continuouslyMonitorsConnectorAndTasks() throws IOException {
		String compose = read("docker-compose.oci.yml");
		String debezium = serviceBlock(compose, "debezium");
		String monitor = serviceBlock(compose, "debezium-connector-monitor");
		String app = serviceBlock(compose, "app");

		assertThat(debezium)
			.contains("./docker/debezium/connect-distributed.properties:"
				+ "/opt/kafka/config/connect-distributed.properties:ro");
		assertThat(monitor)
			.contains("docker/debezium/monitor-connector.sh")
			.contains("condition: service_completed_successfully")
			.contains("restart: unless-stopped")
			.contains("healthcheck:")
			.contains("CONNECTOR_MONITOR_STATE_FILE");
		assertThat(app)
			.contains("debezium-connector-monitor:")
			.contains("condition: service_healthy");
	}

	private DeploymentAttempt failDeploymentAt(String failureMarker) throws Exception {
		return failDeploymentAt(failureMarker, false);
	}

	private DeploymentAttempt failDeploymentAt(String failureMarker, boolean cachedAppImage) throws Exception {
		return failDeploymentAt(failureMarker, cachedAppImage, "");
	}

	private DeploymentAttempt failDeploymentAt(String failureMarker, boolean cachedAppImage, String digest)
		throws Exception {
		Path deployment = tempDir.resolve("failed-deployment");
		Files.createDirectories(deployment);
		Files.writeString(deployment.resolve(".env.oci"), "DB_ROOT_PASSWORD=test\n");
		Files.writeString(deployment.resolve("docker-compose.oci.yml"), "services: {}\n");
		Path dockerLog = tempDir.resolve("failed-docker.log");
		Path fakeDocker = tempDir.resolve("failed-docker");
		Files.writeString(fakeDocker, """
			#!/bin/sh
			printf 'APP_IMAGE=%s\\n' "$APP_IMAGE" >> "$FAKE_DOCKER_LOG"
			printf '%s\\n' "$*" >> "$FAKE_DOCKER_LOG"
			case "$*" in
			  "image inspect "*) [ "$FAKE_APP_IMAGE_CACHED" = true ]; exit $? ;;
			  *"$FAKE_DOCKER_FAILURE"*) exit 42 ;;
			esac
			exit 0
			""");
		assertThat(fakeDocker.toFile().setExecutable(true)).isTrue();
		ProcessBuilder builder = new ProcessBuilder(
			"/bin/sh", Path.of("scripts/deploy-oci.sh").toAbsolutePath().toString()).redirectErrorStream(true);
		builder.environment().put("DEPLOY_DIR", deployment.toString());
		builder.environment().put("DOCKER_BIN", fakeDocker.toString());
		builder.environment().put("IMAGE_REPO", "ghcr.io/eeoos/airbob");
		builder.environment().put("IMAGE_TAG", "reviewed-sha");
		builder.environment().put("IMAGE_DIGEST", digest);
		builder.environment().put("APP_IMAGE", "stale-image:latest");
		builder.environment().put("FAKE_DOCKER_LOG", dockerLog.toString());
		builder.environment().put("FAKE_DOCKER_FAILURE", failureMarker);
		builder.environment().put("FAKE_APP_IMAGE_CACHED", Boolean.toString(cachedAppImage));
		Process process = builder.start();
		boolean completed = process.waitFor(5, TimeUnit.SECONDS);
		if (!completed) {
			process.descendants().forEach(ProcessHandle::destroyForcibly);
			process.destroyForcibly();
			process.waitFor(1, TimeUnit.SECONDS);
		}
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(completed).withFailMessage(output).isTrue();
		return new DeploymentAttempt(process.exitValue(), Files.exists(dockerLog) ? Files.readString(dockerLog) : "",
			output);
	}

	private record DeploymentAttempt(int exitCode, String commands, String output) {
	}

	// 앱 클래스패스의 Flyway 버전(flyway-core의 internal/version.txt), 배포 Flyway 이미지는 이 버전과 같아야 함
	private static String applicationFlywayVersion() throws IOException {
		try (InputStream version = Flyway.class.getResourceAsStream("internal/version.txt")) {
			assertThat(version).as("flyway-core version resource").isNotNull();
			return new String(version.readAllBytes(), StandardCharsets.UTF_8).strip();
		}
	}

	// 서비스 블록의 image 값(주석 제외)
	private static String imageOf(String serviceBlock) {
		Matcher image = Pattern.compile("(?m)^\\s+image:\\s*(\\S+)").matcher(serviceBlock);
		assertThat(image.find()).as("service image").isTrue();
		return image.group(1);
	}

	private String read(String path) throws IOException {
		return Files.readString(Path.of(path));
	}

	private String serviceBlock(String compose, String serviceName) {
		String marker = "  " + serviceName + ":";
		int markerStart = compose.indexOf("\n" + marker + "\n");
		int start = compose.startsWith(marker + "\n")
			? 0
			: markerStart >= 0 ? markerStart + 1 : -1;
		assertThat(start).as("service %s exists", serviceName).isGreaterThanOrEqualTo(0);

		int end = compose.length();
		for (int cursor = compose.indexOf('\n', start) + 1; cursor > 0 && cursor < compose.length();) {
			int nextLine = compose.indexOf('\n', cursor);
			if (nextLine < 0) {
				nextLine = compose.length();
			}
			String line = compose.substring(cursor, nextLine);
			if (line.matches("  [a-zA-Z0-9_-]+:")) {
				end = cursor;
				break;
			}
			cursor = nextLine + 1;
		}
		return compose.substring(start, end);
	}
}
