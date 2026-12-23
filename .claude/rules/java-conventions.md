---
paths:
  - "**/src/**/*.java"
---

# Java conventions

The rules and their reasons are in `docs/development/coding-convention.md`. The build already fails on
formatting, the code rules (`CodingRulesTest`), most naming rules (`NamingRulesTest`, `TestNamingRulesTest`,
and the Spotless lint on test method names), the test mock APIs (Spotless), and the `context` tag on tests that
start a Spring context or a container (`TestClassificationRulesTest`). This file lists only what
review checks.

## Names

- Use English words, never romanized Korean. Put a Korean test description in `@DisplayName`.
- Packages are lowercase; classes are UpperCamelCase; methods and variables are lowerCamelCase; constants are
  UPPER_SNAKE_CASE (`retryCount`, not `retry_count`); test methods may also use `_`.
- Capitalize only the first letter of an abbreviation, two-letter ones included: `userId`, `ioError`, not
  `userID`. Do not copy an enum constant into a method name (`returnsCardDescription`, not `CARD_description`).
- Name classes with nouns and interfaces with nouns or adjectives. Start methods with a verb or a
  preposition (`toCondition`). In test code, a helper that builds or reads and returns a value
  (test data, a fixture, a REST Docs descriptor or snippet, or a value read from the database or an API response)
  may instead be named with a noun for what it returns (`sessionCookie`, `pageInfoFields`, `accommodation(...)`,
  `rows`, `tableExists`); a verb name such as `createValidRequest` or `readTimeZone` is also fine.
  The same applies to argument factories that JUnit selects through `@MethodSource`: test `rejectsInvalidUpdates`
  uses `@MethodSource("invalidUpdates")` to reach factory `invalidUpdates`. When the annotation omits the name,
  JUnit looks for a factory with the test method's own name, so the factory keeps it. A static factory declared on
  its own return type follows the `from`/`of` rule under Design.
- Use one-letter names only for short-lived variables such as loop indexes and lambda parameters.
- Spring Data derived queries have no `_`: `existsByWishlistMemberIdAndAccommodationId`.
- Pair Writer verbs by meaning: `create`/`delete` the entity itself, `add`/`remove` an item in another
  entity's collection, `update`/`change` a value, `record` a history row.
- Name an integration event `<Subject><PastParticiple>V<n>`, such as `AccommodationSearchRefreshRequestedV1`.
- Name a query with `get` in a `core.domain` `@Service`, even when its first word would be another verb such
  as `show` or `browse`, and in any controller, including one mapped with
  `@RequestMapping(method = GET)`; the tests check `@GetMapping` methods and only the common other verbs.
- In test code too: outside controller `request` and `response` packages no class ends with `Dto`, and a
  `@TestFactory` method that returns a value starts with a lowercase English word like any test method (`_`
  allowed); the Spotless lint reads `void` declarations only.
- A class that JUnit runs ends with `Test`, also where the test rule cannot judge it: a class that inherits an
  abstract parent's `@Nested` class (the rule checks only the parent), the class around one marked with a
  composed `@Nested` annotation, and a class whose tests use only a composed `@Test` annotation.
  Elsewhere the rule is stricter than JUnit: a concrete class with test methods, inherited ones included,
  must end with `Test` even if JUnit skips it (a private class, an inner class without `@Nested`, a class whose
  inherited tests are all overridden without `@Test`); rename it or move the test methods out.
- Name domain input records `NewXxx` for creation and `XxxPatch` for a partial update that keeps null fields
  (`docs/development/coding-convention.md`, "이름"). When to make an input record is in
  `docs/architecture/code-structure.md` ("Business 입출력과 도메인 레코드").

## Design

Apply these to code you write or change; existing code is not rewritten for them. The comment rule below is the one
exception: it covers the whole file you touch.

- Inject through the constructor: `private final` fields with `@RequiredArgsConstructor`, or a written
  constructor when it needs `@Value` parameters or logic.
- Log with `@Slf4j`; use `LoggerFactory` only for a named logger such as `airbob.sql.trace`.
- Entities use `@Getter` and `@NoArgsConstructor(access = AccessLevel.PROTECTED)`, never `@Setter` or
  `@Data`; change state through a method that names the change (`Reservation.confirm()`), and never name a
  state change `set...`, even without arguments.
- Write request/response DTOs, and any type made for domain inputs or outputs, as records; pass simple
  values and return entity IDs as they are.
- Name a static factory `from` when it converts one other type and `of` when it builds from several values.
- Exceptions: a failure reported to clients with an error code is a `CoreException` carrying its `ErrorType`,
  with no subclass per failure; an external or infrastructure failure is a `RuntimeException` subclass named
  for it (client modules do not know core exceptions); a broken invariant is `IllegalStateException` (or a
  subclass) and a bad argument is `IllegalArgumentException`.
- Put `@Transactional` on the method that owns the transaction, usually a business method and, in a flow
  that opens a transaction per step, that step's implement method (`PaymentOperationLeaseManager.claim()`);
  `readOnly = true` for queries that read the database. Do not put it on a method that coordinates steps
  outside a transaction, such as `PaymentOperationExecutionService.execute()` (the execution fence refuses an
  active transaction) or a flow that opens a new transaction per attempt.
- Use `Optional` for return values and for record components that may be absent, never for method
  parameters or class fields.
- Write comments in Korean in the noun-ending note style (개조식): end each statement with a noun, add no trailing
  period, and start each statement on a new line (a long one may wrap). When you touch a file, translate all of its
  English prose comments (Javadoc and Python docstrings included) into this style. When you change part of an
  existing Korean comment, rewrite that whole comment block (one Javadoc or docstring is one block) in this style.
  Leave structural markers such as `// given`, `// when`, and `// then`, and tool directives such as
  `// @formatter:off`, `# noqa`, `# shellcheck disable=...`, and the version comment after a pinned action SHA, as
  they are. Keep code names and types as they are. Write log messages and internal exception messages in English;
  client-facing text comes from `ErrorType`. The same comment rule covers every other file type (Gradle, Python,
  shell, YAML); it is in `docs/development/coding-convention.md`.

## Tests

- A test that starts a Spring context or a Testcontainers container in a way `TestClassificationRulesTest` does not
  detect (its annotation list, context classes, `org.testcontainers` dependencies, dependencies on the outer
  `SharedContainers` or `SharedElasticsearch` class, and their `CleanupExtension` registered with `@ExtendWith`)
  also carries the `context` tag (a `@SpringBootTest` test extends `ContextTest`). Tests with the `restdocs` tag
  (REST Docs tests) are left out of this classification.
- The `context` tag check applies enclosing tags to a class with a direct `@Nested` or with no test methods it
  recognizes (directly annotated `@Test` and the like, inherited ones included). Review that the tag reaches the
  test itself for a runnable static nested class that holds only `@Nested` tests, a static nested class whose
  tests use only a composed `@Test`, an inner class marked with a composed `@Nested` that has recognized test
  methods, and a `static` class marked `@Nested` (none among the tests JUnit ran when the check was added,
  private rule fixtures aside).
- Mock with BDDMockito: `given(...).willReturn(...)`, `willThrow(...).given(mock)`, `then(mock).should()`,
  `then(mock).shouldHaveNoInteractions()`, and `then(mock).should(inOrder)` instead of `inOrder.verify(...)`.
  Keep `lenient().when(...)`, which has no BDDMockito form.
- Give every new test a Korean `@DisplayName` that states the behavior.
- Pick the narrowest test: `@ExtendWith(MockitoExtension.class)` for units, `@ContainerDataJpaTest` (a
  `@DataJpaTest` on the shared MySQL and Redis containers) for queries, and a `@SpringBootTest` that extends
  `ContainerContextTest` across layers and for MySQL contracts (see `CLAUDE.md`). A test that needs an empty
  schema, such as a migration check up to a given version, creates its own database in the shared MySQL with
  `SharedContainers.createDatabase()`. An Elasticsearch test uses `SharedElasticsearch` and registers
  `@ExtendWith(SharedElasticsearch.CleanupExtension.class)`, which deletes the `accommodations*` indices before each
  class; no entry point registers it for you. Do not start containers per class with `@Container` and
  `@DynamicPropertySource` in new tests. The exception is a test that makes its container fail (stop, kill, fill
  memory): it starts its own, because a failing shared container breaks the other tests in the same run.
  A test that creates DDL or a trigger in the shared database
  (`airbobdb_test`) undoes it in `@AfterEach`, `@AfterAll`, or `finally`; a changed migrated table fails the next
  class. Databases from `createDatabase()` are outside that cleanup and check. Both entry points close their
  context after each class (`@DirtiesContext`), so a test does not declare it again: context keys rarely match, so
  reuse saves little, and a cached context keeps database connections and in-memory state such as the common code
  cache. Both entry points pin the MySQL and Redis connection properties (general and detail-cache Redis host, port,
  URL, and credentials) to the shared containers, so a test on them cannot override these; build a test that needs
  another address, such as a detail-cache Redis failure, outside the entry points (for example with
  `ApplicationContextRunner`).
- Wait for asynchronous results with Awaitility, not a fixed `Thread.sleep`.
- Assert a client-facing failure by its `ErrorType`, not its class:
  `isInstanceOfSatisfying(CoreException.class, exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.X))`.

