package com.ourspots.api.dto

import com.ourspots.domain.household.entity.HouseholdHoldingKind
import com.ourspots.domain.household.entity.HouseholdHoldingMarket
import com.ourspots.domain.household.entity.HouseholdPayer
import jakarta.validation.Validation
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HouseholdHoldingRequestValidationTest {

    private val validator = Validation.buildDefaultValidatorFactory().validator

    private fun stock(
        market: HouseholdHoldingMarket? = null,
        symbol: String? = null,
        quantity: BigDecimal? = null,
        avgPrice: BigDecimal? = null,
        name: String? = "삼성전자",
        principal: Long? = 100_000L
    ) = HouseholdHoldingRequest(
        kind = HouseholdHoldingKind.STOCK, owner = HouseholdPayer.JINWOO, name = name, broker = "토스증권",
        principal = principal, evaluation = 110_000L, market = market, symbol = symbol, quantity = quantity, avgPrice = avgPrice
    )

    private fun messages(request: HouseholdHoldingRequest) = validator.validate(request).map { it.message }

    @Test
    fun manualStock_withoutPriceTracking_shouldBeValid() {
        assertTrue(messages(stock()).isEmpty())
    }

    @Test
    fun trackedStock_withMarketSymbolAndQuantity_shouldBeValid() {
        assertTrue(messages(stock(HouseholdHoldingMarket.KOSPI, "005930", BigDecimal("10"), BigDecimal("95500"))).isEmpty())
    }

    @Test
    fun trackedStock_whenOnlySomeTrackingFieldsPresent_shouldBeInvalid() {
        val onlyMarket = messages(stock(market = HouseholdHoldingMarket.KOSPI))
        val missingQuantity = messages(stock(market = HouseholdHoldingMarket.US, symbol = "CPNG"))
        val missingMarket = messages(stock(symbol = "CPNG", quantity = BigDecimal.ONE))

        val expected = listOf("시세 자동 갱신은 시장, 종목 코드, 수량을 모두 입력해야 합니다.")
        assertEquals(expected, onlyMarket)
        assertEquals(expected, missingQuantity)
        assertEquals(expected, missingMarket)
    }

    @Test
    fun quantity_whenZeroOrNegative_shouldBeInvalid() {
        assertTrue(messages(stock(HouseholdHoldingMarket.CRYPTO, "BTC", BigDecimal.ZERO)).isNotEmpty())
        assertTrue(messages(stock(HouseholdHoldingMarket.CRYPTO, "BTC", BigDecimal("-1"))).isNotEmpty())
    }

    @Test
    fun symbol_whenContainsIllegalCharacters_shouldBeInvalid() {
        assertTrue(messages(stock(HouseholdHoldingMarket.KOSPI, "../admin", BigDecimal.ONE)).isNotEmpty())
        assertTrue(messages(stock(HouseholdHoldingMarket.KOSPI, "삼성전자", BigDecimal.ONE)).isNotEmpty())
    }

    @Test
    fun symbol_whenYahooStyleTicker_shouldBeValid() {
        assertTrue(messages(stock(HouseholdHoldingMarket.US, "BRK.B", BigDecimal.ONE)).isEmpty())
    }

    @Test
    fun stock_withoutNameOrPrincipal_shouldBeInvalid() {
        assertTrue(messages(stock(name = null)).isNotEmpty())
        assertTrue(messages(stock(principal = null)).isNotEmpty())
    }

    @Test
    fun cash_withoutBroker_shouldBeInvalid() {
        val request = HouseholdHoldingRequest(kind = HouseholdHoldingKind.CASH, owner = HouseholdPayer.JINWOO, evaluation = 1_000L)

        assertTrue(messages(request).contains("예수금은 증권사가 필요합니다."))
    }

    @Test
    fun owner_whenFamily_shouldBeInvalid() {
        val request = stock().copy(owner = HouseholdPayer.FAMILY)

        assertTrue(messages(request).contains("대상자는 진우 또는 초영이어야 합니다."))
    }
}
