package kr.kro.airbob.core.support.validation;

import jakarta.validation.GroupSequence;
import jakarta.validation.groups.Default;

/**
 * 목록 개수를 먼저 보는 검증 순서
 * 개수가 넘치면 항목을 검증하지 않음, 항목마다 위반을 만들면 1MiB 본문 하나로 힙이 부족해짐
 * 목록의 Size에 ListSize 그룹을 달고 컨트롤러 매개변수에 @Validated(ListSizeFirst.class)를 씀
 */
@GroupSequence({ListSizeFirst.ListSize.class, Default.class})
public interface ListSizeFirst {

	interface ListSize {}
}
