package com.ourspots.domain.household.service

import com.ourspots.domain.household.entity.HouseholdHoldingMarket
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withServerError
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestTemplate
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MarketPriceServiceTest {

    private lateinit var server: MockRestServiceServer
    private lateinit var service: MarketPriceService

    @BeforeEach
    fun setUp() {
        val restTemplate = RestTemplate()
        // 출처별로 호출 순서를 강제하지 않고 URL만 맞으면 응답(폴백 순서는 각 테스트가 어떤 URL을 기대하는지로 검증)
        server = MockRestServiceServer.bindTo(restTemplate).ignoreExpectOrder(true).build()
        service = MarketPriceService(restTemplate)
    }

    private fun yahoo(price: String, currency: String) =
        """{"chart":{"result":[{"meta":{"regularMarketPrice":$price,"currency":"$currency"}}]}}"""

    private fun expectJson(urlPart: String, body: String) {
        server.expect(requestTo(containsString(urlPart))).andRespond(withSuccess(body, MediaType.APPLICATION_JSON))
    }

    private fun assertPrice(expected: String, actual: BigDecimal) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected but was $actual")

    @Test
    fun quote_whenKospi_shouldUseNaverPrice() {
        expectJson("stock/005930/basic", """{"closePrice":"71,200"}""")

        val quote = service.quote(HouseholdHoldingMarket.KOSPI, "005930")

        assertPrice("71200", quote.priceKrw)
        assertNull(quote.fxRate)
    }

    @Test
    fun quote_whenKosdaq_shouldUseNaverPrice() {
        expectJson("stock/247540/basic", """{"closePrice":"150,000"}""")

        assertPrice("150000", service.quote(HouseholdHoldingMarket.KOSDAQ, "247540").priceKrw)
    }

    @Test
    fun quote_whenNaverFailsForKospi_shouldFallBackToYahooKsSuffix() {
        server.expect(requestTo(containsString("stock/005930/basic"))).andRespond(withServerError())
        expectJson("chart/005930.KS", yahoo("71200.0", "KRW"))

        assertPrice("71200", service.quote(HouseholdHoldingMarket.KOSPI, "005930").priceKrw)
    }

    @Test
    fun quote_whenNaverFailsForKosdaq_shouldFallBackToYahooKqSuffix() {
        server.expect(requestTo(containsString("stock/247540/basic"))).andRespond(withServerError())
        expectJson("chart/247540.KQ", yahoo("150000.0", "KRW"))

        assertPrice("150000", service.quote(HouseholdHoldingMarket.KOSDAQ, "247540").priceKrw)
    }

    @Test
    fun quote_whenCrypto_shouldUseUpbitKrwPrice() {
        expectJson("markets=KRW-BTC", """[{"market":"KRW-BTC","trade_price":130000000.0}]""")

        assertPrice("130000000", service.quote(HouseholdHoldingMarket.CRYPTO, "btc").priceKrw)
    }

    @Test
    fun quote_whenUpbitFailsForCrypto_shouldFallBackToYahooKrwPair() {
        server.expect(requestTo(containsString("markets=KRW-XRP"))).andRespond(withServerError())
        expectJson("chart/XRP-KRW", yahoo("3100.5", "KRW"))

        assertPrice("3100.5", service.quote(HouseholdHoldingMarket.CRYPTO, "XRP").priceKrw)
    }

    @Test
    fun quote_whenUs_shouldMultiplyUsdPriceByFxRate() {
        expectJson("chart/CPNG", yahoo("28.0", "USD"))
        expectJson("chart/KRW=X", yahoo("1380.0", "KRW"))

        val quote = service.quote(HouseholdHoldingMarket.US, "CPNG")

        assertPrice("38640", quote.priceKrw)
        assertPrice("1380", quote.fxRate!!)
    }

    @Test
    fun quote_whenUsAndYahooFxFails_shouldFallBackToFrankfurter() {
        expectJson("chart/CPNG", yahoo("28.0", "USD"))
        server.expect(requestTo(containsString("chart/KRW=X"))).andRespond(withServerError())
        expectJson("frankfurter", """{"base":"USD","rates":{"KRW":1375.5}}""")

        assertPrice("1375.5", service.quote(HouseholdHoldingMarket.US, "CPNG").fxRate!!)
    }

    @Test
    fun quote_whenUsSymbolIsNotUsd_shouldFail() {
        expectJson("chart/005930", yahoo("71200.0", "KRW"))

        assertFailsWith<MarketPriceException> { service.quote(HouseholdHoldingMarket.US, "005930") }
    }

    @Test
    fun quote_whenAllSourcesFail_shouldThrow() {
        server.expect(requestTo(containsString("chart/005930.KS"))).andRespond(withServerError())
        server.expect(requestTo(containsString("stock/005930/basic"))).andRespond(withServerError())

        assertFailsWith<MarketPriceException> { service.quote(HouseholdHoldingMarket.KOSPI, "005930") }
    }

    @Test
    fun quote_whenSymbolHasIllegalCharacters_shouldRejectWithoutCallingApi() {
        assertFailsWith<MarketPriceException> { service.quote(HouseholdHoldingMarket.KOSPI, "../admin") }
        server.verify()
    }
}
