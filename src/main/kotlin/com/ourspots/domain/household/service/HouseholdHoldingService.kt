package com.ourspots.domain.household.service

import com.ourspots.api.dto.HouseholdBudgetMetaResponse
import com.ourspots.api.dto.HouseholdHoldingHistoryResponse
import com.ourspots.api.dto.HouseholdHoldingRequest
import com.ourspots.api.dto.HouseholdHoldingResponse
import com.ourspots.common.notification.HoldingLineSummary
import com.ourspots.common.notification.HoldingSummaryReport
import com.ourspots.common.notification.OwnerHoldingSummary
import com.ourspots.common.notification.TelegramNotificationService
import com.ourspots.common.util.findByIdOrThrow
import com.ourspots.common.util.restoreSoftDeleted
import com.ourspots.domain.household.entity.HouseholdHistoryAction
import com.ourspots.domain.household.entity.HouseholdHolding
import com.ourspots.domain.household.entity.HouseholdHoldingHistory
import com.ourspots.domain.household.entity.HouseholdHoldingKind
import com.ourspots.domain.household.entity.HouseholdPayer
import com.ourspots.domain.household.repository.HouseholdHoldingHistoryRepository
import com.ourspots.domain.household.repository.HouseholdHoldingRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Service
@Transactional(readOnly = true)
class HouseholdHoldingService(
    private val holdingRepository: HouseholdHoldingRepository,
    private val historyRepository: HouseholdHoldingHistoryRepository,
    private val telegramNotificationService: TelegramNotificationService
) {

    companion object {
        // 이 일수 넘게 저장(확인)되지 않은 종목은 "시세가 오래됨"으로 표시
        const val STALE_DAYS = 7L
        const val CASH_NAME = "예수금"
        private val MONTH_DAY = DateTimeFormatter.ofPattern("M/d")
    }

    fun getHoldings(includeDeleted: Boolean): List<HouseholdHoldingResponse> =
        holdingRepository.findAllForDashboard(includeDeleted).map { HouseholdHoldingResponse.from(it) }

    // 프론트 localStorage 캐시 검증용 — 컨트롤러가 수입/예산 항목 meta와 합쳐서 응답
    fun getMeta(): HouseholdBudgetMetaResponse =
        HouseholdBudgetMetaResponse(count = holdingRepository.count(), lastModified = holdingRepository.findMaxUpdatedAt())

    @Transactional
    fun create(request: HouseholdHoldingRequest): HouseholdHoldingResponse {
        val entity = HouseholdHolding(
            kind = request.kind,
            owner = request.owner,
            name = nameOf(request),
            broker = request.broker?.trim()?.takeIf { it.isNotEmpty() },
            principal = principalOf(request),
            evaluation = request.evaluation,
            purchaseDate = purchaseDateOf(request),
            priceUpdatedAt = LocalDateTime.now(),
            memo = request.memo
        )
        val saved = holdingRepository.save(entity)
        historyRepository.save(HouseholdHoldingHistory.from(saved, HouseholdHistoryAction.CREATE))
        return HouseholdHoldingResponse.from(saved)
    }

    @Transactional
    fun update(id: Long, request: HouseholdHoldingRequest): HouseholdHoldingResponse {
        val entity = holdingRepository.findByIdOrThrow(id, "Household holding")

        entity.kind = request.kind
        entity.owner = request.owner
        entity.name = nameOf(request)
        entity.broker = request.broker?.trim()?.takeIf { it.isNotEmpty() }
        entity.principal = principalOf(request)
        entity.evaluation = request.evaluation
        entity.purchaseDate = purchaseDateOf(request)
        entity.memo = request.memo
        // 값이 그대로여도 저장했다는 것 자체가 "시세를 다시 확인했다"는 뜻이라 항상 갱신
        entity.priceUpdatedAt = LocalDateTime.now()

        val saved = holdingRepository.save(entity)
        historyRepository.save(HouseholdHoldingHistory.from(saved, HouseholdHistoryAction.UPDATE))
        return HouseholdHoldingResponse.from(saved)
    }

    @Transactional
    fun delete(id: Long) {
        val entity = holdingRepository.findByIdOrThrow(id, "Household holding")
        holdingRepository.delete(entity)
        historyRepository.save(HouseholdHoldingHistory.from(entity, HouseholdHistoryAction.DELETE))
    }

    @Transactional
    fun restore(id: Long): HouseholdHoldingResponse {
        val saved = restoreSoftDeleted(id, "Household holding", holdingRepository::findByIdIncludingDeleted) { holdingRepository.save(it) }
        historyRepository.save(HouseholdHoldingHistory.from(saved, HouseholdHistoryAction.RESTORE))
        return HouseholdHoldingResponse.from(saved)
    }

    fun getHistory(id: Long): List<HouseholdHoldingHistoryResponse> =
        historyRepository.findByHoldingId(id).map { HouseholdHoldingHistoryResponse.from(it) }

    // 텔레그램 발송(외부 HTTP 호출)이 DB 트랜잭션 안에 있으면 그 시간 내내 커넥션 풀(운영 5개)의 커넥션 하나를
    // 붙잡게 되므로 트랜잭션 없이 실행 — 조회는 리포지토리 자체의 짧은 트랜잭션으로 충분함
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun sendSummary(today: LocalDate = LocalDate.now()) {
        val holdings = holdingRepository.findAllForDashboard(false)
        telegramNotificationService.notifyHoldingSummary(buildReport(holdings, today))
    }

    // 알림 내용 조립 — 손익/수익률은 종목(STOCK)만 계산하고 예수금(CASH)은 별도 합계로만 보여줌
    // (전체 계좌 총액 = 투자 평가금액 + 예수금, 화면의 투자 현황 표와 동일한 구조)
    internal fun buildReport(holdings: List<HouseholdHolding>, today: LocalDate): HoldingSummaryReport {
        val stocks = holdings.filter { it.kind == HouseholdHoldingKind.STOCK }
        val cash = holdings.filter { it.kind == HouseholdHoldingKind.CASH }

        val owners = listOf(HouseholdPayer.JINWOO, HouseholdPayer.CHOYOUNG).mapNotNull { owner ->
            // 투자원금 큰 순(같으면 평가금액 큰 순, 그래도 같으면 등록순) — 원금이 비어있는 종목은 0으로 취급
            val ownerStocks = stocks.filter { it.owner == owner }
                .sortedWith(compareByDescending<HouseholdHolding> { it.principal ?: 0L }.thenByDescending { it.evaluation }.thenBy { it.id })
            val ownerCash = cash.filter { it.owner == owner }.sumOf { it.evaluation }
            if (ownerStocks.isEmpty() && ownerCash == 0L) return@mapNotNull null

            val evaluation = ownerStocks.sumOf { it.evaluation }
            val principal = ownerStocks.sumOf { it.principal ?: 0L }
            OwnerHoldingSummary(
                ownerLabel = ownerLabel(owner),
                accountTotal = evaluation + ownerCash,
                investPrincipal = principal,
                investEvaluation = evaluation,
                investProfit = evaluation - principal,
                investProfitRatePercent = ratePercent(evaluation - principal, principal),
                cash = ownerCash,
                lines = ownerStocks.map { stock ->
                    val stockPrincipal = stock.principal ?: 0L
                    HoldingLineSummary(
                        name = stock.name,
                        principal = stockPrincipal,
                        evaluation = stock.evaluation,
                        profit = stock.evaluation - stockPrincipal,
                        profitRatePercent = ratePercent(stock.evaluation - stockPrincipal, stockPrincipal)
                    )
                }
            )
        }

        val totalPrincipal = stocks.sumOf { it.principal ?: 0L }
        val totalEvaluation = stocks.sumOf { it.evaluation }
        val totalCash = cash.sumOf { it.evaluation }

        val staleNotes = holdings
            .filter { it.priceUpdatedAt.toLocalDate().isBefore(today.minusDays(STALE_DAYS)) }
            .sortedBy { it.priceUpdatedAt }
            .map { "${it.name}(${it.priceUpdatedAt.toLocalDate().format(MONTH_DAY)})" }

        return HoldingSummaryReport(
            asOfText = "${today.format(MONTH_DAY)}(${today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.KOREAN)})",
            accountTotal = totalEvaluation + totalCash,
            investPrincipal = totalPrincipal,
            investEvaluation = totalEvaluation,
            investProfit = totalEvaluation - totalPrincipal,
            investProfitRatePercent = ratePercent(totalEvaluation - totalPrincipal, totalPrincipal),
            cash = totalCash,
            owners = owners,
            staleNotes = staleNotes
        )
    }

    private fun ratePercent(profit: Long, principal: Long): Double? =
        if (principal > 0) profit * 100.0 / principal else null

    private fun ownerLabel(owner: HouseholdPayer): String = when (owner) {
        HouseholdPayer.JINWOO -> "진우"
        HouseholdPayer.CHOYOUNG -> "초영"
        HouseholdPayer.FAMILY -> "가족"
    }

    // 예수금은 종목명/투자원금/매수일을 받지 않고 고정값·null로 정리해서 저장 — 화면에서 보내오는 값과 무관하게
    // "예수금 행은 항상 이름=예수금, 원금·매수일 없음"이라는 불변식을 서버가 보장
    private fun nameOf(request: HouseholdHoldingRequest): String =
        if (request.kind == HouseholdHoldingKind.CASH) CASH_NAME else request.name!!.trim()

    private fun principalOf(request: HouseholdHoldingRequest): Long? =
        if (request.kind == HouseholdHoldingKind.CASH) null else request.principal

    private fun purchaseDateOf(request: HouseholdHoldingRequest): LocalDate? =
        if (request.kind == HouseholdHoldingKind.CASH) null else request.purchaseDate
}
