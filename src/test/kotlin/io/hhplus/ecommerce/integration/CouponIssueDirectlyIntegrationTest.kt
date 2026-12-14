package io.hhplus.ecommerce.integration

import io.hhplus.ecommerce.application.usecases.CouponUseCase
import io.hhplus.ecommerce.config.TestContainersConfig
import io.hhplus.ecommerce.config.TestRedisConfig
import io.hhplus.ecommerce.exception.CouponException
import io.hhplus.ecommerce.infrastructure.persistence.entity.CouponJpaEntity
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
}
