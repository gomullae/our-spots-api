package com.ourspots.domain.household.service

import com.ourspots.api.dto.HoldingPriceRefreshResponse
import com.ourspots.api.dto.HoldingQuoteResponse
import com.ourspots.api.dto.HouseholdBudgetMetaResponse
import com.ourspots.api.dto.HouseholdHoldingHistoryResponse
import com.ourspots.api.dto.HouseholdHoldingRequest
import com.ourspots.api.dto.HouseholdHoldingResponse
import com.ourspots.common.notification.HoldingLineSummary
import com.ourspots.common.notification.HoldingSummaryReport
import com.ourspots.common.notification.OwnerHoldingSummary
import com.ourspots.common.notification.TelegramNotificationService
import com.ourspots.common.exception.ServiceUnavailableException
import com.ourspots.common.util.findByIdOrThrow
import com.ourspots.common.util.restoreSoftDeleted
import com.ourspots.domain.household.entity.HouseholdHistoryAction
import com.ourspots.domain.household.entity.HouseholdHolding
import com.ourspots.domain.household.entity.HouseholdHoldingHistory
import com.ourspots.domain.household.entity.HouseholdHoldingKind
import com.ourspots.domain.household.entity.HouseholdHoldingMarket
import com.ourspots.domain.household.entity.HouseholdPayer
import com.ourspots.domain.household.repository.HouseholdHoldingHistoryRepository
import com.ourspots.domain.household.repository.HouseholdHoldingRepository
import org.slf4j.LoggerFactory
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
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
    private val telegramNotificationService: TelegramNotificationService,
    private val marketPriceService: MarketPriceService
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    companion object {
        // 마지막 저장/시세 갱신 후 이 일수 이상 지난 종목은 "시세가 오래됨"으로 표시
        const val STALE_DAYS = 7L
        // 텔레그램 전송 직전 자동 갱신은 마지막 갱신 후 이 시간 이상 지난 종목만 시도(화면의 "시세 갱신" 버튼과 같은 기준)
        const val AUTO_REFRESH_HOURS = 24L
        // 이력 화면에는 최근 이 개수만 보여줌
        const val HISTORY_VIEW_LIMIT = 10
        // 시세 갱신할 때 그 종목의 이 개월 수보다 오래된 이력은 지움
        const val HISTORY_RETENTION_MONTHS = 6L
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
            memo = request.memo,
            market = trackedOf(request)?.market,
            symbol = trackedOf(request)?.symbol,
            quantity = trackedOf(request)?.quantity,
            avgPrice = avgPriceOf(request)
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
        entity.market = trackedOf(request)?.market
        entity.symbol = trackedOf(request)?.symbol
        entity.quantity = trackedOf(request)?.quantity
        entity.avgPrice = avgPriceOf(request)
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
        historyRepository.findByHoldingId(id, PageRequest.of(0, HISTORY_VIEW_LIMIT)).map { HouseholdHoldingHistoryResponse.from(it) }

    // 텔레그램 발송(외부 HTTP 호출)이 DB 트랜잭션 안에 있으면 그 시간 내내 커넥션 풀(운영 5개)의 커넥션 하나를
    // 붙잡게 되므로 트랜잭션 없이 실행 — 조회는 리포지토리 자체의 짧은 트랜잭션으로 충분함
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun sendSummary(today: LocalDate = LocalDate.now()) {
        refreshStalePrices()
        val holdings = holdingRepository.findAllForDashboard(false)
        telegramNotificationService.notifyHoldingSummary(buildReport(holdings, today))
    }

    // 전송 직전에 마지막 갱신 후 24시간 이상 지난 자동 갱신 종목만 시세 갱신을 시도 — 실패해도(외부 API 막힘 등)
    // 그 종목은 저장된 값으로 두고 요약 전송은 그대로 진행함
    private fun refreshStalePrices() {
        val cutoff = LocalDateTime.now().minusHours(AUTO_REFRESH_HOURS)
        holdingRepository.findAllForDashboard(false)
            .filter {
                it.kind == HouseholdHoldingKind.STOCK && it.market != null && !it.symbol.isNullOrBlank() &&
                    it.quantity != null && !it.priceUpdatedAt.isAfter(cutoff)
            }
            .forEach {
                try {
                    refreshPrice(it.id)
                } catch (e: Exception) {
                    logger.warn("텔레그램 전송 전 시세 갱신 실패 [{}] — 저장된 값으로 전송: {}", it.name, e.message)
                }
            }
    }

    // 폼의 "시세 확인" — 저장 전에 시장/코드가 맞는지, 현재가가 얼마인지 보여주기 위한 조회(외부 HTTP라 트랜잭션 없이)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun quote(market: HouseholdHoldingMarket, symbol: String): HoldingQuoteResponse =
        try {
            marketPriceService.quote(market, symbol).let { HoldingQuoteResponse(it.priceKrw, it.fxRate) }
        } catch (e: MarketPriceException) {
            throw ServiceUnavailableException(e.message ?: "시세를 가져오지 못했습니다.")
        }

    // 종목 하나의 평가금액을 수량 × 현재가(원화)로 갱신. 화면의 "시세 갱신"이 대상 종목마다 이 API를 순서대로 호출해서
    // 진행률(3/9)을 보여주고, 24시간이 안 지난 종목을 건너뛰는 판단도 화면이 함(서버는 요청받은 종목을 그대로 갱신).
    // 외부 HTTP 호출이 DB 트랜잭션 안에 있으면 커넥션을 붙잡으므로 트랜잭션 없이 실행하고 저장은 리포지토리 호출마다 각자 처리.
    // 시세를 못 가져오면 503으로 응답하고 이전 값/갱신일은 그대로 둠(다음에 누르면 자동으로 다시 대상이 됨).
    // 이력은 평가금액이 실제로 바뀐 경우에만 남김(갱신할 때마다 같은 값이 쌓이지 않게)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun refreshPrice(id: Long): HoldingPriceRefreshResponse {
        val holding = holdingRepository.findByIdOrThrow(id, "Household holding")
        val market = holding.market
        val symbol = holding.symbol
        val quantity = holding.quantity
        if (holding.kind != HouseholdHoldingKind.STOCK || market == null || symbol.isNullOrBlank() || quantity == null) {
            throw ServiceUnavailableException("시세 자동 갱신이 설정되지 않은 종목입니다.")
        }

        val quote = try {
            marketPriceService.quote(market, symbol)
        } catch (e: MarketPriceException) {
            logger.warn("시세 조회 실패 [{} {}]: {}", market, symbol, e.message)
            throw ServiceUnavailableException(e.message ?: "시세를 가져오지 못했습니다.")
        }

        val newEvaluation = quantity.multiply(quote.priceKrw).setScale(0, RoundingMode.HALF_UP).toLong()
        val changed = newEvaluation != holding.evaluation
        holding.evaluation = newEvaluation
        holding.priceUpdatedAt = LocalDateTime.now()
        val saved = holdingRepository.save(holding)
        recordRefreshHistory(saved, changed)
        return HoldingPriceRefreshResponse(evaluation = newEvaluation, changed = changed, fxRate = quote.fxRate)
    }

    // 시세 갱신 이력 정리 — 값이 바뀌었으면 REFRESH 이력을 남기되 같은 날 앞선 REFRESH 이력은 지워서 하루 마지막 값 하나로 합치고,
    // 보관 기간(6개월)이 지난 이 종목의 이력도 같이 지움. 이력 정리가 실패해도 이미 저장된 시세 갱신 자체를 실패시키지 않음
    private fun recordRefreshHistory(holding: HouseholdHolding, changed: Boolean) {
        try {
            if (changed) {
                historyRepository.deleteByHoldingIdAndActionSince(holding.id, HouseholdHistoryAction.REFRESH, LocalDate.now().atStartOfDay())
                historyRepository.save(HouseholdHoldingHistory.from(holding, HouseholdHistoryAction.REFRESH))
            }
            historyRepository.deleteOlderThan(holding.id, LocalDateTime.now().minusMonths(HISTORY_RETENTION_MONTHS))
        } catch (e: Exception) {
            logger.warn("시세 갱신 이력 정리 실패 [{}]: {}", holding.name, e.message)
        }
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
            .filter { !it.priceUpdatedAt.toLocalDate().isAfter(today.minusDays(STALE_DAYS)) }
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

    // 시세 추적 정보 — CASH이거나 시장/코드/수량 중 하나라도 없으면 null(수동 종목). 요청 검증이 "전부 있거나 전부 없음"을 보장하지만
    // 서버에서도 한 번 더 정리해서 불완전한 값이 저장되지 않게 함
    private data class Tracked(val market: HouseholdHoldingMarket, val symbol: String, val quantity: BigDecimal)

    private fun trackedOf(request: HouseholdHoldingRequest): Tracked? {
        if (request.kind == HouseholdHoldingKind.CASH) return null
        val market = request.market ?: return null
        val symbol = request.symbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null
        val quantity = request.quantity ?: return null
        return Tracked(market, symbol, quantity)
    }

    // 평균 매입단가는 수량이 있는 종목에서만 의미가 있음
    private fun avgPriceOf(request: HouseholdHoldingRequest): BigDecimal? =
        if (trackedOf(request) == null) null else request.avgPrice
}
