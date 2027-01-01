package core.it.support

import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.sql.SQLException
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * 통합 테스트 스키마의 일부 테이블을 배포용 SQL 파일(db/pending 또는 db/release)의 CREATE TABLE 로 다시 만들고,
 * 이미 있는 테이블을 고치는 배포용 SQL 파일(ALTER)을 그 위에 적용한다.
 *
 * 통합 테스트 스키마는 Hibernate 가 엔티티로 만들기 때문에 외래키와 CHECK 제약이 없다.
 * ON DELETE CASCADE 처럼 그 제약에 기대는 동작은 실제 배포 DDL 로 바꾼 뒤에 검증해야 한다.
 * DDL 은 암묵적으로 커밋되므로 트랜잭션 밖(@BeforeAll, @BeforeEach)에서 호출한다.
 */
object DeploymentSqlSchema {
    /**
     * [tablesInDropOrder] 를 순서대로 지운 뒤(자식 테이블 먼저) [sqlFileName] 의 CREATE TABLE 문을 파일에 적힌 순서로 실행한다.
     */
    fun recreate(
        jdbcTemplate: JdbcTemplate,
        sqlFileName: String,
        tablesInDropOrder: List<String>,
    ) {
        val statements = createTableStatements(sqlFileName)
        require(statements.isNotEmpty()) { "$sqlFileName 에 CREATE TABLE 문이 없습니다" }
        tablesInDropOrder.forEach { table ->
            require(TABLE_NAME.matches(table)) { "테이블 이름 형식이 아닙니다: $table" }
            jdbcTemplate.execute("DROP TABLE IF EXISTS `$table`")
        }
        statements.forEach(jdbcTemplate::execute)
    }

    /**
     * 이미 있는 테이블을 고치는 스크립트 [sqlFileName] 의 변경 구간(VERIFY 주석 앞까지)을 파일에 적힌 순서로 실행한다.
     * 스크립트가 세션 변수와 PREPARE 를 쓰므로 모든 문장을 한 연결에서 실행한다.
     * 스크립트가 다시 실행해도 되게 쓰여 있으면 여러 번 불러도 된다.
     */
    fun apply(
        jdbcTemplate: JdbcTemplate,
        sqlFileName: String,
    ) {
        val statements = statements(section(sqlFileName, from = null, until = VERIFY_MARKER))
        require(statements.isNotEmpty()) { "$sqlFileName 에 실행할 문장이 없습니다" }
        jdbcTemplate.execute(
            ConnectionCallback { connection ->
                connection.createStatement().use { statement ->
                    try {
                        statements.forEach { statement.execute(it) }
                    } catch (e: SQLException) {
                        // 스크립트가 연 트랜잭션을 풀에 돌려주는 연결에 남기지 않는다.
                        runCatching { statement.execute("ROLLBACK") }
                        throw e
                    }
                }
            },
        )
    }

    /**
     * [sqlFileName] 의 VERIFY 구간에 적힌 조회를 순서대로 실행해 결과를 돌려준다.
     * 스크립트에 적어 둔 기대값이 실제 적용 결과와 맞는지 테스트에서 확인할 때 쓴다.
     */
    fun verify(
        jdbcTemplate: JdbcTemplate,
        sqlFileName: String,
    ): List<List<Map<String, Any?>>> {
        val queries = statements(section(sqlFileName, from = VERIFY_MARKER, until = ROLLBACK_MARKER))
        require(queries.isNotEmpty() && queries.all { it.startsWith("SELECT", ignoreCase = true) }) {
            "$sqlFileName 의 VERIFY 구간은 조회문으로만 이루어져야 합니다"
        }
        return queries.map { jdbcTemplate.queryForList(it) }
    }

    private fun createTableStatements(sqlFileName: String): List<String> =
        statements(Files.readAllLines(locate(sqlFileName)))
            .filter { it.startsWith("CREATE TABLE", ignoreCase = true) }

    /** 주석 줄을 뺀 뒤 `;` 로 나눈 문장들. 문장 안의 문자열에 `;` 가 없는 스크립트만 다룬다. */
    private fun statements(lines: List<String>): List<String> =
        lines
            .filterNot { it.trimStart().startsWith("--") }
            .joinToString("\n")
            .split(";")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** [from] 표식 줄부터 [until] 표식 줄 앞까지. 표식이 null 이면 파일의 처음, 표식 줄이 없으면 파일의 끝까지다. */
    private fun section(
        sqlFileName: String,
        from: Regex?,
        until: Regex,
    ): List<String> {
        val lines = Files.readAllLines(locate(sqlFileName))
        val start = if (from == null) 0 else lines.indexOfFirst { from.containsMatchIn(it) }
        require(start >= 0) { "$sqlFileName 에 $from 구간이 없습니다" }
        val untilIndex = lines.withIndex().firstOrNull { (index, line) -> index > start && until.containsMatchIn(line) }
        val end = untilIndex?.index ?: lines.size
        return lines.subList(start, end)
    }

    /** 파일은 적용 전에는 db/pending, 적용 후에는 db/release/{시각}/ 에 있으므로 db 아래 전체에서 이름으로 찾는다. */
    private fun locate(sqlFileName: String): Path {
        val dbDirectory =
            generateSequence(Paths.get("").toAbsolutePath()) { it.parent }
                .map { it.resolve("db") }
                .firstOrNull { it.isDirectory() && it.resolve("README.md").toFile().isFile }
                ?: error("저장소의 db 디렉터리를 찾지 못했습니다")
        val matches =
            Files.walk(dbDirectory).use { paths ->
                paths.filter { Files.isRegularFile(it) && it.name == sqlFileName }.toList()
            }
        check(matches.size == 1) { "$sqlFileName 파일이 ${matches.size}개입니다: $matches" }
        return matches.single()
    }

    private val TABLE_NAME = Regex("^[a-z][a-z0-9_]{0,63}$")
    private val VERIFY_MARKER = Regex("^-- VERIFY\\b")
    private val ROLLBACK_MARKER = Regex("^-- ROLLBACK\\b")
}
