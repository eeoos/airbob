package kr.kro.airbob.test.api;

import java.util.Collection;
import java.util.Comparator;

/**
 * 오류 행의 AsciiDoc 표
 * 같은 행은 한 번만, 상태와 코드 순서로 정렬
 */
final class ErrorTable {

	private ErrorTable() {}

	static String render(Collection<ErrorRow> rows) {
		StringBuilder table = new StringBuilder("[cols=\"1,1,3,3\"]\n|===\n|상태 |코드 |메시지 |상황\n");
		rows.stream()
			.distinct()
			.sorted(Comparator.comparingInt(ErrorRow::status).thenComparing(ErrorRow::code))
			.forEach(row -> table.append("\n|").append(row.status())
				.append("\n|`").append(row.code()).append('`')
				.append("\n|").append(escapeCell(row.message()))
				.append("\n|").append(escapeCell(row.situation())).append('\n'));
		return table.append("|===\n").toString();
	}

	private static String escapeCell(String text) {
		return text.replace("|", "\\|");
	}
}
