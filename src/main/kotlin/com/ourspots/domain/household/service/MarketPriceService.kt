package com.ourspots.domain.household.service

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.ourspots.api.dto.HouseholdHoldingRequest
import com.ourspots.common.util.RestTemplateFactory
import com.ourspots.domain.household.entity.HouseholdHoldingMarket
import org.slf4j.LoggerFactory
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.client.RestTemplate
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant

class MarketPriceException(message: String) : RuntimeException(message)

// priceKrw: 원화 환산 현재가(미국 주식은 달러 현재가 × 환율), fxRate: 적용한 달러/원 환율(원화 종목은 null)
data class MarketQuote(val priceKrw: BigDecimal, val fxRate: BigDecimal?)

// 투자 현황 종목의 현재가(원화)를 외부 시세 API에서 가져옴 — 지연 시세여도 상관없는 용도라 키가 필요 없는 공개 엔드포인트만 사용.
// 한 곳이 막혀도 되도록 시장별로 출처를 이중화: 국내 = 네이버 금융 → Yahoo / 코인 = 업비트 → Yahoo / 미국 = Yahoo(+환율은 Yahoo → Frankfurter)
// Yahoo/네이버는 비공식 엔드포인트라 언제든 막히거나 바뀔 수 있음 — 실패하면 호출부가 그 종목만 이전 값을 유지함
@Service
class MarketPriceService(
    private val restTemplate: RestTemplate = RestTemplateFactory.create(connectTimeoutSeconds = 3, readTimeoutSeconds = 5),
    private val objectMapper: ObjectMapper = ObjectMapper()
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    private data class CachedFx(val rate: BigDecimal, val fetchedAt: Instant)

    @Volatile
    private var cachedFx: CachedFx? = null

    companion object {
        private const val YAHOO_CHART_URL = "https://query1.finance.yahoo.com/v8/finance/chart/{symbol}?range=1d&interval=1d"
        private const val NAVER_BASIC_URL = "https://m.stock.naver.com/api/stock/{code}/basic"
        private const val UPBIT_TICKER_URL = "https://api.upbit.com/v1/ticker?markets={market}"
        private const val FRANKFURTER_URL = "https://api.frankfurter.dev/v1/latest?base=USD&symbols=KRW"
        private const val USER_AGENT = "Mozilla/5.0"
        // 한 번 "시세 갱신"에서 미국 종목이 여러 개여도 환율은 한 번만 조회하도록 짧게 캐시
        private val FX_CACHE_TTL = Duration.ofMinutes(5)
        private val SYMBOL_REGEX = Regex(HouseholdHoldingRequest.SYMBOL_PATTERN)
    }

    fun quote(market: HouseholdHoldingMarket, symbol: String): MarketQuote {
        val code = symbol.trim().uppercase()
        if (!SYMBOL_REGEX.matches(code)) throw MarketPriceException("종목 코드 형식이 올바르지 않습니다.")

        return when (market) {
            HouseholdHoldingMarket.KOSPI -> MarketQuote(
                firstSuccess("$code 시세", { naverPrice(code) }, { yahooKrwPrice("$code.KS") }), null
            )
            HouseholdHoldingMarket.KOSDAQ -> MarketQuote(
                firstSuccess("$code 시세", { naverPrice(code) }, { yahooKrwPrice("$code.KQ") }), null
            )
            HouseholdHoldingMarket.CRYPTO -> MarketQuote(
                firstSuccess("$code 시세", { upbitPrice(code) }, { yahooKrwPrice("$code-KRW") }), null
            )
            HouseholdHoldingMarket.US -> {
                val (price, currency) = yahooPrice(code)
                if (currency != "USD") throw MarketPriceException("$code 은(는) 미국(USD) 종목이 아닙니다.")
                val fx = usdKrw()
                MarketQuote(price.multiply(fx), fx)
            }
        }
    }

    // 달러/원 환율 — Yahoo → Frankfurter 순, 둘 다 실패하면 마지막으로 성공한 값(오래됐어도)을 사용
    fun usdKrw(): BigDecimal {
        val cached = cachedFx
        if (cached != null && Duration.between(cached.fetchedAt, Instant.now()) < FX_CACHE_TTL) return cached.rate

        val fetched = try {
            firstSuccess("환율", { yahooPrice("KRW=X").first }, { frankfurterRate() })
        } catch (e: MarketPriceException) {
            if (cached != null) {
                logger.warn("환율 조회 실패 — 마지막으로 성공한 값 사용: {}", e.message)
                return cached.rate
            }
            throw e
        }
        cachedFx = CachedFx(fetched, Instant.now())
        return fetched
    }

    // 앞 출처부터 차례로 시도해서 처음 성공한 값을 반환 — 전부 실패하면 던짐(각 실패 원인은 로그에 남김)
    private fun firstSuccess(label: String, vararg sources: () -> BigDecimal): BigDecimal {
        for (source in sources) {
            try {
                return source()
            } catch (e: Exception) {
                logger.warn("{} 조회 실패: {}", label, e.message)
            }
        }
        throw MarketPriceException("$label 을(를) 가져오지 못했습니다.")
    }

    private fun getJson(url: String, vararg uriVariables: String): JsonNode {
        val headers = HttpHeaders().apply {
            set(HttpHeaders.USER_AGENT, USER_AGENT)
            accept = listOf(MediaType.APPLICATION_JSON)
        }
        val body = restTemplate.exchange(url, HttpMethod.GET, HttpEntity<Void>(headers), String::class.java, *uriVariables).body
            ?: throw MarketPriceException("응답이 비어 있습니다.")
        return objectMapper.readTree(body)
    }

    // 현재가와 통화 — 장 마감 후에는 종가가 regularMarketPrice로 내려옴
    private fun yahooPrice(ticker: String): Pair<BigDecimal, String> {
        val meta = getJson(YAHOO_CHART_URL, ticker).path("chart").path("result").path(0).path("meta")
        val price = meta.path("regularMarketPrice")
        if (!price.isNumber) throw MarketPriceException("Yahoo에 $ticker 시세가 없습니다.")
        return price.decimalValue() to meta.path("currency").asText("")
    }

    private fun yahooKrwPrice(ticker: String): BigDecimal {
        val (price, currency) = yahooPrice(ticker)
        if (currency != "KRW") throw MarketPriceException("Yahoo $ticker 통화가 KRW가 아닙니다($currency).")
        return price
    }

    // 네이버 금융 모바일 API — closePrice는 "71,200" 같은 콤마 문자열. 정규장 이후 NXT 시간외 체결가까지 반영돼서(Yahoo는
    // 15:30 정규장 종가만) 증권사 앱 현재가와 같아서 국내는 이쪽을 먼저 씀
    private fun naverPrice(code: String): BigDecimal {
        val text = getJson(NAVER_BASIC_URL, code).path("closePrice").asText("").replace(",", "")
        return text.toBigDecimalOrNull() ?: throw MarketPriceException("네이버에 $code 시세가 없습니다.")
    }

    // 업비트 원화 마켓 현재가 — 거래소 현물 코인의 실제 체결 가격
    private fun upbitPrice(code: String): BigDecimal {
        val price = getJson(UPBIT_TICKER_URL, "KRW-$code").path(0).path("trade_price")
        if (!price.isNumber) throw MarketPriceException("업비트에 KRW-$code 시세가 없습니다.")
        return price.decimalValue()
    }

    private fun frankfurterRate(): BigDecimal {
        val rate = getJson(FRANKFURTER_URL).path("rates").path("KRW")
        if (!rate.isNumber) throw MarketPriceException("Frankfurter 환율이 없습니다.")
        return rate.decimalValue()
    }
}
