package io.hhplus.ecommerce.integration

import io.hhplus.ecommerce.application.services.CouponService
import io.hhplus.ecommerce.application.usecases.CouponUseCase
import io.hhplus.ecommerce.config.TestContainersConfig
import io.hhplus.ecommerce.config.TestRedisConfig
import io.hhplus.ecommerce.exception.CouponException
import io.hhplus.ecommerce.infrastructure.persistence.entity.CouponJpaEntity
import io.hhplus.ecommerce.infrastructure.persistence.entity.UserCouponJpaEntity
import io.hhplus.ecommerce.infrastructure.persistence.repository.CouponJpaRepository
import io.hhplus.ecommerce.infrastructure.persistence.repository.UserCouponJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.redis.core.RedisTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDateTime

/**
 * Kafka 컨슈머가 호출하는 쿠폰 발급 경로(issueCouponDirectly) 테스트.
 * Redis에 quota 키가 없는 상태(쿠폰을 DB에만 넣은 상태)에서 시작한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Tag("integration")
@Tag("redis-required")
@ActiveProfiles("test")
@Import(TestContainersConfig::class, TestRedisConfig::class)
class CouponIssueDirectlyIntegrationTest : IntegrationTestBase() {

    @Autowired private lateinit var couponUseCase: CouponUseCase
    @Autowired private lateinit var couponService: CouponService
    @Autowired private lateinit var couponRepository: CouponJpaRepository
    @Autowired private lateinit var userCouponRepository: UserCouponJpaRepository
    @Autowired private lateinit var redisTemplate: RedisTemplate<String, String>

    @BeforeEach
    fun setUp() {
        // 발급 캐시 키만 지운다 (coupon:queue:* 는 건드리지 않음)
        listOf("coupon:quota:*", "coupon:count:*", "coupon:issued:*")
            .flatMap { redisTemplate.keys(it) }
            .takeIf { it.isNotEmpty() }?.let { redisTemplate.delete(it) }
        userCouponRepository.deleteAll()
        couponRepository.deleteAll()
    }

    private fun saveCoupon(totalQuantity: Int): Long = couponRepository.save(
        CouponJpaEntity(
            id = 0L,
            code = "DIRECT_${System.nanoTime()}",
            name = "선착순 쿠폰",
            discountRate = 10,
            totalQuantity = totalQuantity,
            issuedQuantity = 0,
            startDate = LocalDateTime.now().minusDays(1),
            endDate = LocalDateTime.now().plusDays(1)
        )
    ).id

    @Test
    @DisplayName("Redis에 quota 키가 없어도 DB의 총수량으로 발급한다")
    fun issuesWithoutPreinitializedQuota() {
        val couponId = saveCoupon(totalQuantity = 2)

        couponUseCase.issueCouponDirectly(couponId, 1L)
        couponUseCase.issueCouponDirectly(couponId, 2L)

        assertThatThrownBy { couponUseCase.issueCouponDirectly(couponId, 3L) }
            .isInstanceOf(CouponException.CouponExhausted::class.java)
        assertThat(userCouponRepository.findAll()).hasSize(2)
    }

    @Test
    @DisplayName("발급받은 쿠폰을 사용하면 기존 행이 USED로 바뀌고 새 행은 생기지 않는다")
    fun useCouponUpdatesExistingRow() {
        val couponId = saveCoupon(totalQuantity = 10)
        couponUseCase.issueCouponDirectly(couponId, 1L)

        val issued = couponService.validateUserCoupon(1L, couponId)
        couponService.useCoupon(issued)

        val rows = userCouponRepository.findAll()
        assertThat(rows).hasSize(1)
        assertThat(rows[0].status).isEqualTo("USED")
        assertThat(rows[0].usedAt).isNotNull()
    }

    @Test
    @DisplayName("Redis 발급 기록이 사라져도 이미 사용한 쿠폰을 다시 발급해 되살리지 않는다")
    fun reissueDoesNotReviveUsedCoupon() {
        val couponId = saveCoupon(totalQuantity = 10)
        couponUseCase.issueCouponDirectly(couponId, 1L)
        couponService.useCoupon(couponService.validateUserCoupon(1L, couponId))
        redisTemplate.delete("coupon:issued:$couponId") // Redis 유실 상황

        assertThatThrownBy { couponUseCase.issueCouponDirectly(couponId, 1L) }
            .isInstanceOf(CouponException.AlreadyIssuedCoupon::class.java)
        assertThat(userCouponRepository.findAll().single().status).isEqualTo("USED")
    }

    @Test
    @DisplayName("같은 사용자에게 같은 쿠폰을 DB에 두 번 저장할 수 없다")
    fun userCouponIsUniquePerUserAndCoupon() {
        val couponId = saveCoupon(totalQuantity = 10)
        fun userCoupon() = UserCouponJpaEntity(userId = 1L, couponId = couponId, couponName = "선착순 쿠폰", discountRate = 10)

        userCouponRepository.saveAndFlush(userCoupon())

        assertThatThrownBy { userCouponRepository.saveAndFlush(userCoupon()) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
