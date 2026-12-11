package com.ourspots.domain.household.service

import com.ourspots.api.dto.HouseholdHoldingRequest
import com.ourspots.common.notification.TelegramNotificationService
import com.ourspots.domain.household.entity.HouseholdHolding
import com.ourspots.domain.household.entity.HouseholdHoldingHistory
import com.ourspots.domain.household.entity.HouseholdHoldingKind
import com.ourspots.domain.household.entity.HouseholdPayer
import com.ourspots.domain.household.repository.HouseholdHoldingHistoryRepository
import com.ourspots.domain.household.repository.HouseholdHoldingRepository
import io.mockk.MockKAnnotations
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HouseholdHoldingServiceTest {

    @MockK
    private lateinit var holdingRepository: HouseholdHoldingRepository

    @MockK(relaxed = true)
    private lateinit var historyRepository: HouseholdHoldingHistoryRepository

    @MockK(relaxed = true)
    private lateinit var telegramNotificationService: TelegramNotificationService

    @InjectMockKs
    private lateinit var service: HouseholdHoldingService

    private val today = LocalDate.of(2026, 12, 7)

    @BeforeEach
    fun setUp() {
        MockKAnnotations.init(this)
        // JpaRepository.save()처럼 자기 자신(S : T)을 반환하는 제네릭 메서드는 relaxed mock이 올바른 타입을 못 만들어서
        // 명시적 스텁이 필요함(HouseholdBudgetServiceTest와 동일한 이유)
        every { historyRepository.save(any()) } returns mockk(relaxed = true)
        every { holdingRepository.save(any()) } answers { firstArg() }
    }

    private fun stock(
        id: Long = 1,
        owner: HouseholdPayer = HouseholdPayer.JINWOO,
        name: String,
        principal: Long,
        evaluation: Long,
        purchaseDate: LocalDate? = null,
        priceUpdatedAt: LocalDateTime = today.atTime(10, 0)
    ) = HouseholdHolding(
        id = id, kind = HouseholdHoldingKind.STOCK, owner = owner, name = name, broker = "토스증권",
        principal = principal, evaluation = evaluation, purchaseDate = purchaseDate, priceUpdatedAt = priceUpdatedAt
    )

    private fun cash(id: Long = 100, owner: HouseholdPayer = HouseholdPayer.JINWOO, evaluation: Long) = HouseholdHolding(
        id = id, kind = HouseholdHoldingKind.CASH, owner = owner, name = "예수금", broker = "토스증권",
        principal = null, evaluation = evaluation, priceUpdatedAt = today.atTime(10, 0)
    )

    @Nested
    @DisplayName("create")
    inner class Create {

        @Test
        fun create_whenCash_shouldFixNameAndClearPrincipalAndPurchaseDate() {
            val request = HouseholdHoldingRequest(
                kind = HouseholdHoldingKind.CASH, owner = HouseholdPayer.JINWOO, name = "무시되는 이름",
                broker = " 토스증권 ", principal = 5_000L, evaluation = 1_500_000L, purchaseDate = today
            )
            val saved = slot<HouseholdHolding>()
            every { holdingRepository.save(capture(saved)) } answers { firstArg() }

            service.create(request)

            assertEquals("예수금", saved.captured.name)
            assertEquals("토스증권", saved.captured.broker)
            assertNull(saved.captured.principal)
            assertNull(saved.captured.purchaseDate)
            assertEquals(1_500_000L, saved.captured.evaluation)
        }

        @Test
        fun create_whenStock_shouldKeepPrincipalAndPurchaseDate() {
            val request = HouseholdHoldingRequest(
                kind = HouseholdHoldingKind.STOCK, owner = HouseholdPayer.CHOYOUNG, name = " 카카오 ",
                broker = "키움증권", principal = 1_800_000L, evaluation = 1_500_000L, purchaseDate = LocalDate.of(2026, 1, 12)
            )
            val saved = slot<HouseholdHolding>()
            every { holdingRepository.save(capture(saved)) } answers { firstArg() }

            service.create(request)

            assertEquals("카카오", saved.captured.name)
            assertEquals(1_800_000L, saved.captured.principal)
            assertEquals(LocalDate.of(2026, 1, 12), saved.captured.purchaseDate)
            verify(exactly = 1) { historyRepository.save(any<HouseholdHoldingHistory>()) }
        }
    }

    @Nested
    @DisplayName("update")
    inner class Update {

        @Test
        fun update_shouldRefreshPriceUpdatedAtEvenWhenValuesUnchanged() {
            val old = LocalDateTime.of(2026, 1, 1, 0, 0)
            val entity = stock(name = "삼성전자", principal = 2_600_000L, evaluation = 2_950_000L, priceUpdatedAt = old)
            every { holdingRepository.findById(1L) } returns Optional.of(entity)
            val request = HouseholdHoldingRequest(
                kind = HouseholdHoldingKind.STOCK, owner = HouseholdPayer.JINWOO, name = "삼성전자",
                broker = "토스증권", principal = 2_600_000L, evaluation = 2_950_000L
            )

            service.update(1L, request)

            assertTrue(entity.priceUpdatedAt.isAfter(old))
        }
    }

    @Nested
    @DisplayName("buildReport")
    inner class BuildReport {

        @Test
        fun buildReport_shouldSeparateInvestFromCashAndComputeProfitOnStocksOnly() {
            val holdings = listOf(
                stock(id = 1, name = "삼성전자", principal = 2_600_000L, evaluation = 2_950_000L, purchaseDate = LocalDate.of(2025, 10, 15)),
                stock(id = 2, name = "엔비디아", principal = 2_000_000L, evaluation = 1_800_000L),
                cash(evaluation = 1_500_000L),
                stock(id = 3, owner = HouseholdPayer.CHOYOUNG, name = "카카오", principal = 1_800_000L, evaluation = 1_500_000L),
                cash(id = 101, owner = HouseholdPayer.CHOYOUNG, evaluation = 800_000L)
            )

            val report = service.buildReport(holdings, today)

            // 전체 계좌 총액 = 투자 평가금액 + 예수금
            assertEquals(2_950_000L + 1_800_000L + 1_500_000L + 2_300_000L, report.accountTotal)
            assertEquals(6_250_000L, report.investEvaluation)
            assertEquals(6_400_000L, report.investPrincipal)
            assertEquals(-150_000L, report.investProfit)
            assertEquals(2_300_000L, report.cash)

            val jinwoo = report.owners.first { it.ownerLabel == "진우" }
            assertEquals(4_750_000L + 1_500_000L, jinwoo.accountTotal)
            assertEquals(1_500_000L, jinwoo.cash)
            assertEquals(4_600_000L, jinwoo.investPrincipal)
            // 종목은 투자원금 큰 순
            assertEquals(listOf("삼성전자", "엔비디아"), jinwoo.lines.map { it.name })
            assertEquals(2_600_000L, jinwoo.lines.first().principal)
            assertEquals(2_950_000L, jinwoo.lines.first().evaluation)
            assertEquals(350_000L, jinwoo.lines.first().profit)
            assertEquals(13.46, jinwoo.lines.first().profitRatePercent!!, 0.01)
        }

        @Test
        fun buildReport_shouldSortStocksByPrincipalDescendingNotByEvaluation() {
            val holdings = listOf(
                // 평가금액은 A가 더 크지만 투자원금은 B가 더 큼 → B가 먼저
                stock(id = 1, name = "A", principal = 1_000_000L, evaluation = 3_000_000L),
                stock(id = 2, name = "B", principal = 2_000_000L, evaluation = 1_000_000L),
                // 원금이 같으면 평가금액 큰 순
                stock(id = 3, name = "C", principal = 500_000L, evaluation = 400_000L),
                stock(id = 4, name = "D", principal = 500_000L, evaluation = 600_000L)
            )

            val report = service.buildReport(holdings, today)

            assertEquals(listOf("B", "A", "D", "C"), report.owners.first().lines.map { it.name })
        }

        @Test
        fun buildReport_shouldFormatAsOfTextWithKoreanDayOfWeek() {
            val report = service.buildReport(listOf(stock(name = "삼성전자", principal = 100L, evaluation = 110L)), today)

            // 2026-12-07은 월요일
            assertEquals("12/7(월)", report.asOfText)
        }

        @Test
        fun buildReport_whenOwnerHasNoHoldings_shouldSkipThatOwner() {
            val report = service.buildReport(listOf(stock(name = "삼성전자", principal = 100L, evaluation = 110L)), today)

            assertEquals(listOf("진우"), report.owners.map { it.ownerLabel })
        }

        @Test
        fun buildReport_shouldFlagHoldingsNotUpdatedForMoreThanSevenDays() {
            val holdings = listOf(
                stock(id = 1, name = "카카오", principal = 100L, evaluation = 90L, priceUpdatedAt = LocalDateTime.of(2026, 11, 28, 9, 0)),
                stock(id = 2, name = "삼성전자", principal = 100L, evaluation = 110L, priceUpdatedAt = LocalDateTime.of(2026, 12, 6, 9, 0))
            )

            val report = service.buildReport(holdings, today)

            assertEquals(listOf("카카오(11/28)"), report.staleNotes)
        }

        @Test
        fun buildReport_whenPrincipalIsZero_shouldReturnNullRate() {
            val report = service.buildReport(listOf(stock(name = "무상주", principal = 0L, evaluation = 50_000L)), today)

            assertNull(report.owners.first().lines.first().profitRatePercent)
            assertNull(report.investProfitRatePercent)
        }
    }

    @Nested
    @DisplayName("sendSummary")
    inner class SendSummary {

        @Test
        fun sendSummary_shouldSendReportToTelegram() {
            every { holdingRepository.findAllForDashboard(false) } returns listOf(stock(name = "삼성전자", principal = 100L, evaluation = 110L))

            service.sendSummary(today)

            verify(exactly = 1) { telegramNotificationService.notifyHoldingSummary(any()) }
        }
    }

    @Nested
    @DisplayName("getMeta")
    inner class GetMeta {

        @Test
        fun getMeta_shouldReturnCountAndLastModified() {
            val lastModified = LocalDateTime.of(2026, 12, 7, 9, 0)
            every { holdingRepository.count() } returns 7L
            every { holdingRepository.findMaxUpdatedAt() } returns lastModified

            val result = service.getMeta()

            assertEquals(7L, result.count)
            assertEquals(lastModified, result.lastModified)
        }
    }
}
