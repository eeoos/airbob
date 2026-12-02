package kr.kro.airbob.test.api;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 테스트가 실제로 확인한 오류만 모은 operation별 {@code error-codes.adoc} 표
 * 선언만 있는 오류는 제외
 * operation 하나는 테스트 클래스 하나가 문서화, 테스트 순차 실행 전제
 */
public final class DocumentedErrors {

	static final String FILE_NAME = "error-codes.adoc";
	private static final String NO_ERROR = "이 API만의 오류는 없다. 인증, 요청 본문, 커서 같은 공통 오류는 \"공통 오류\" 절을 본다.\n";

	private static final Map<String, Class<?>> OWNERS = new LinkedHashMap<>();
	private static final Map<String, List<Row>> ERRORS = new LinkedHashMap<>();
	private static Class<?> current;

	private DocumentedErrors() {}

	public static synchronized void begin(Class<?> owner) {
		current = owner;
	}

	public static synchronized void registerOperation(String operation) {
		if (current == null) {
			throw new IllegalStateException("No test class is documenting " + operation);
		}
		Class<?> owner = OWNERS.putIfAbsent(operation, current);
		if (owner != null && owner != current) {
			throw new IllegalStateException(operation + " is already documented by " + owner.getSimpleName()
				+ "; document one controller in one test class");
		}
	}

	/**
	 * 테스트가 상태와 코드를 단언한 뒤에 호출
	 */
	public static synchronized void record(String operation, String code, int status, String message,
		String situation) {
		registerOperation(operation);
		ERRORS.computeIfAbsent(operation, key -> new ArrayList<>()).add(new Row(status, code, message, situation));
	}

	public static synchronized Set<String> getOperations(Class<?> owner) {
		return OWNERS.entrySet().stream()
			.filter(entry -> entry.getValue() == owner)
			.map(Map.Entry::getKey)
			.collect(Collectors.toCollection(LinkedHashSet::new));
	}

	public static synchronized void writeFor(Class<?> owner, Path snippets) throws IOException {
		for (String operation : getOperations(owner)) {
			Path file = snippets.resolve(operation).resolve(FILE_NAME);
			Files.createDirectories(file.getParent());
			Files.writeString(file, toTable(ERRORS.getOrDefault(operation, List.of())));
		}
	}

	static synchronized void reset() {
		OWNERS.clear();
		ERRORS.clear();
		current = null;
	}

	private static String toTable(List<Row> rows) {
		if (rows.isEmpty()) {
			return NO_ERROR;
		}
		StringBuilder table = new StringBuilder("[cols=\"1,1,3,3\"]\n|===\n|상태 |코드 |메시지 |상황\n");
		rows.stream()
			.distinct()
			.sorted(Comparator.comparingInt(Row::status).thenComparing(Row::code))
			.forEach(row -> table.append("\n|").append(row.status())
				.append("\n|`").append(row.code()).append('`')
				.append("\n|").append(escapeCell(row.message()))
				.append("\n|").append(escapeCell(row.situation())).append('\n'));
		return table.append("|===\n").toString();
	}

	private static String escapeCell(String text) {
		return text.replace("|", "\\|");
	}

	private record Row(int status, String code, String message, String situation) {
	}
}
