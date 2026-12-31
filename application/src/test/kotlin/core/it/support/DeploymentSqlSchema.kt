package core.it.support

import org.springframework.jdbc.core.JdbcTemplate
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * 통합 테스트 스키마의 일부 테이블을 배포용 SQL 파일(db/pending 또는 db/release)의 CREATE TABLE 로 다시 만든다.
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

    private fun createTableStatements(sqlFileName: String): List<String> =
        Files.readAllLines(locate(sqlFileName))
            .filterNot { it.trimStart().startsWith("--") }
            .joinToString("\n")
            .split(";")
            .map { it.trim() }
            .filter { it.startsWith("CREATE TABLE", ignoreCase = true) }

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
}
