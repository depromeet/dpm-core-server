package core.it.coffeeChat.home

import core.application.coffeeChat.banner.application.service.CoffeeChatBannerManagerVerifier
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerQueryService
import core.application.coffeeChat.banner.application.service.CoffeeChatVisibleBannerReader
import core.application.coffeeChat.home.application.service.CoffeeChatHomeQueryService
import core.application.coffeeChat.home.application.service.CoffeeChatHomeSnapshotReader
import core.application.image.FakeImageStoragePort
import core.application.image.application.properties.ImageStorageProperties
import core.application.image.application.service.ImageQueryService
import core.application.member.application.service.role.CurrentCohortRoleResolver
import core.it.coffeeChat.banner.ProbedMemberProfileCards
import core.it.coffeeChat.request.CoffeeChatMyRequestMySqlIntegrationTestApplication
import core.persistence.authorization.repository.RoleRepository
import core.persistence.coffeeChat.banner.repository.CoffeeChatBannerRepository
import core.persistence.image.repository.ImageRepository
import core.persistence.member.repository.MemberActivityRepository
import core.persistence.member.repository.MemberProfileCardRepository
import core.persistence.member.repository.cohort.MemberCohortRepository
import core.persistence.member.repository.role.MemberRoleRepository
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.datasource.DelegatingDataSource
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.Statement
import java.util.Collections
import javax.sql.DataSource

/**
 * 커피챗 홈 요약 MySQL 통합 테스트 전용 컨텍스트.
 *
 * 내 커피챗 목록 통합 테스트의 컨텍스트([CoffeeChatMyRequestMySqlIntegrationTestApplication])를 그대로 올리고
 * 배너 조회(저장소·이미지 조회·기수 소속)와 홈 조회만 더한다. 신청 생성·수락·거절·철회, 열어두기 변경, 알림 기록으로 만든 상태를
 * 같은 데이터에서 홈으로 읽고, 홈의 예정 건수를 내 커피챗 예정 목록과 견주기 위해서다.
 * 이미지 저장소만 대역([FakeImageStoragePort])이다. 읽기 URL 발급이 외부 호출이기 때문이다.
 *
 * 홈 조회는 jOOQ 저장소와 JPA 저장소(배너·이미지)를 함께 쓰므로, 실행한 SQL 은 연결에서 센다([SqlRecorder]).
 */
@Configuration(proxyBeanMethods = false)
@Import(
    CoffeeChatMyRequestMySqlIntegrationTestApplication::class,
    CoffeeChatBannerRepository::class,
    ImageRepository::class,
    MemberCohortRepository::class,
    MemberRoleRepository::class,
    MemberActivityRepository::class,
    RoleRepository::class,
    ImageQueryService::class,
    CurrentCohortRoleResolver::class,
    CoffeeChatBannerManagerVerifier::class,
    CoffeeChatBannerQueryService::class,
    CoffeeChatVisibleBannerReader::class,
    CoffeeChatHomeSnapshotReader::class,
    CoffeeChatHomeQueryService::class,
)
class CoffeeChatHomeMySqlIntegrationTestApplication {
    /** 회원 자격은 실제 저장소가 판정하고, 확인한 직후에 테스트가 끼어들 수 있다. */
    @Bean
    @Primary
    fun probedMemberProfileCards(repository: MemberProfileCardRepository): ProbedMemberProfileCards =
        ProbedMemberProfileCards(repository)

    @Bean
    fun imageStoragePort(): FakeImageStoragePort = FakeImageStoragePort()

    @Bean
    fun imageStorageProperties(): ImageStorageProperties = ImageStorageProperties()

    companion object {
        private val recorder = SqlRecorder()

        @JvmStatic
        @Bean
        fun sqlRecorder(): SqlRecorder = recorder

        /** 연결 풀을 [RecordingDataSource] 로 감싼다. JPA 와 jOOQ 와 JdbcTemplate 이 모두 감싼 것을 받는다. */
        @JvmStatic
        @Bean
        fun recordingDataSourcePostProcessor(): BeanPostProcessor =
            object : BeanPostProcessor {
                override fun postProcessAfterInitialization(
                    bean: Any,
                    beanName: String,
                ): Any =
                    if (bean is DataSource && bean !is RecordingDataSource) {
                        RecordingDataSource(bean, recorder)
                    } else {
                        bean
                    }
            }
    }
}

/** [capture] 가 도는 동안 연결로 나간 SQL 을 모은다. 그 밖에는 아무것도 남기지 않는다. */
class SqlRecorder {
    @Volatile private var sink: MutableList<String>? = null

    fun record(sql: String) {
        sink?.add(sql)
    }

    /** [action] 이 실행한 SQL 을 실행 순서대로 돌려준다. 값은 바인딩 전의 문장이다. */
    fun capture(action: () -> Unit): List<String> {
        val statements = Collections.synchronizedList(mutableListOf<String>())
        sink = statements
        try {
            action()
        } finally {
            sink = null
        }
        return statements.toList()
    }
}

/**
 * 연결이 준비하거나 실행하는 SQL 문장을 [SqlRecorder] 에 알리는 데이터소스. 동작은 감싼 데이터소스 그대로다.
 * 준비된 문장은 준비할 때, 일반 문장은 실행할 때 한 번씩 센다(jOOQ 와 Hibernate 는 조회마다 문장을 한 번 준비해 한 번 실행한다).
 * 격리 수준·읽기 전용 설정과 커밋은 드라이버가 직접 보내므로 세지 않는다.
 */
class RecordingDataSource(
    target: DataSource,
    private val recorder: SqlRecorder,
) : DelegatingDataSource(target) {
    override fun getConnection(): Connection = recording(super.getConnection())

    override fun getConnection(
        username: String,
        password: String,
    ): Connection = recording(super.getConnection(username, password))

    private fun recording(connection: Connection): Connection {
        val recordingStatement: (Any?) -> Any? = { recording(it as Statement) }
        return proxy(Connection::class.java, connection) { name, arguments ->
            if (name == "prepareStatement" || name == "prepareCall") recorder.record(arguments.first() as String)
            if (name == "createStatement") recordingStatement else null
        }
    }

    private fun recording(statement: Statement): Statement =
        proxy(Statement::class.java, statement) { name, arguments ->
            val sql = arguments.firstOrNull()
            if (sql is String && (name.startsWith("execute") || name == "addBatch")) recorder.record(sql)
            null
        }

    /**
     * [target] 으로 넘기기 전에 [before] 를 부른다. [before] 가 함수를 돌려주면 결과를 그 함수로 바꾼다.
     * 동등 비교는 프록시끼리 하도록 여기서 처리한다(대상에 넘기면 프록시와 대상을 비교하게 된다).
     */
    private fun <T : Any> proxy(
        type: Class<T>,
        target: T,
        before: (name: String, arguments: Array<out Any?>) -> ((Any?) -> Any?)?,
    ): T =
        type.cast(
            Proxy.newProxyInstance(javaClass.classLoader, arrayOf(type)) { self, method, arguments ->
                val args: Array<out Any?> = arguments ?: emptyArray()
                when (method.name) {
                    "equals" -> self === args.first()
                    "hashCode" -> System.identityHashCode(self)
                    else -> {
                        val after = before(method.name, args)
                        val result =
                            try {
                                method.invoke(target, *args)
                            } catch (e: InvocationTargetException) {
                                throw e.targetException
                            }
                        if (after != null) after(result) else result
                    }
                }
            },
        )
}
