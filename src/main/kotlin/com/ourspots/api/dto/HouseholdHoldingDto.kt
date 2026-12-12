package com.ourspots.api.dto

import com.ourspots.domain.household.entity.HouseholdHistoryAction
import com.ourspots.domain.household.entity.HouseholdHolding
import com.ourspots.domain.household.entity.HouseholdHoldingHistory
import com.ourspots.domain.household.entity.HouseholdHoldingKind
import com.ourspots.domain.household.entity.HouseholdHoldingMarket
import com.ourspots.domain.household.entity.HouseholdPayer
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

// kind=STOCK: 종목명/투자원금 필수, 매수일 선택 / kind=CASH(예수금): 증권사 필수, 종목명·투자원금·매수일은 무시
data class HouseholdHoldingRequest(
    @field:NotNull val kind: HouseholdHoldingKind,
    @field:NotNull val owner: HouseholdPayer,
    @field:Size(max = 100) val name: String? = null,
    @field:Size(max = 100) val broker: String? = null,
    @field:Min(0) val principal: Long? = null,
    @field:NotNull @field:Min(0) val evaluation: Long,
    val purchaseDate: LocalDate? = null,
    @field:Size(max = 300) val memo: String? = null,
    // 시세 자동 갱신용(선택, STOCK만) — market/symbol/quantity가 모두 있으면 시세 갱신 대상
    val market: HouseholdHoldingMarket? = null,
    @field:Pattern(regexp = SYMBOL_PATTERN, message = "종목 코드 형식이 올바르지 않습니다.")
    val symbol: String? = null,
    @field:DecimalMin("0", inclusive = false) val quantity: BigDecimal? = null,
    @field:DecimalMin("0") val avgPrice: BigDecimal? = null
) {
    companion object {
        // 시세 조회 URL에 그대로 들어가는 값이라 영숫자/.-=만 허용(경로 조작 방지)
        const val SYMBOL_PATTERN = "^[A-Za-z0-9.\\-=]{1,20}$"
    }

    // 자동 갱신은 시장/코드/수량이 셋 다 있어야 계산 가능 — 일부만 있으면 갱신이 영영 안 되므로 저장 단계에서 막음
    @AssertTrue(message = "시세 자동 갱신은 시장, 종목 코드, 수량을 모두 입력해야 합니다.")
    fun isPriceTrackingValid(): Boolean {
        if (kind != HouseholdHoldingKind.STOCK) return true
        val filled = listOf(market != null, !symbol.isNullOrBlank(), quantity != null).count { it }
        return filled == 0 || filled == 3
    }

    // 투자 현황은 부부 개인 계좌 기준이라 가족 공용(FAMILY)은 의미가 없음
    @AssertTrue(message = "대상자는 진우 또는 초영이어야 합니다.")
    fun isOwnerValid(): Boolean = owner != HouseholdPayer.FAMILY

    // 종목은 이름과 투자원금이 없으면 손익을 계산할 수 없어 목록에서 의미가 없음
    @AssertTrue(message = "종목은 종목명과 투자원금이 필요합니다.")
    fun isStockFieldsValid(): Boolean = kind != HouseholdHoldingKind.STOCK || (!name.isNullOrBlank() && principal != null)

    @AssertTrue(message = "예수금은 증권사가 필요합니다.")
    fun isCashFieldsValid(): Boolean = kind != HouseholdHoldingKind.CASH || !broker.isNullOrBlank()
}

data class HouseholdHoldingResponse(
    val id: Long,
    val kind: HouseholdHoldingKind,
    val owner: HouseholdPayer,
    val name: String,
    val broker: String?,
    val principal: Long?,
    val evaluation: Long,
    val purchaseDate: LocalDate?,
    val priceUpdatedAt: LocalDateTime,
    val memo: String?,
    val market: HouseholdHoldingMarket?,
    val symbol: String?,
    val quantity: BigDecimal?,
    val avgPrice: BigDecimal?,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime,
    val deletedAt: LocalDateTime?
) {
    companion object {
        fun from(entity: HouseholdHolding) = HouseholdHoldingResponse(
            id = entity.id,
            kind = entity.kind,
            owner = entity.owner,
            name = entity.name,
            broker = entity.broker,
            principal = entity.principal,
            evaluation = entity.evaluation,
            purchaseDate = entity.purchaseDate,
            priceUpdatedAt = entity.priceUpdatedAt,
            memo = entity.memo,
            market = entity.market,
            symbol = entity.symbol,
            quantity = entity.quantity,
            avgPrice = entity.avgPrice,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
            deletedAt = entity.deletedAt
        )
    }
}

// 폼의 "시세 확인" 응답 — 원화 환산 현재가(미국 주식은 환율 적용 후) + 적용 환율(원화 종목은 null)
data class HoldingQuoteResponse(val priceKrw: BigDecimal, val fxRate: BigDecimal?)

// 종목 하나 "시세 갱신" 결과 — 새 평가금액, 값이 실제로 바뀌었는지, 적용한 환율(미국 종목만)
data class HoldingPriceRefreshResponse(val evaluation: Long, val changed: Boolean, val fxRate: BigDecimal?)

data class HouseholdHoldingHistoryResponse(
    val id: Long,
    val action: HouseholdHistoryAction,
    val kind: HouseholdHoldingKind,
    val owner: HouseholdPayer,
    val name: String,
    val broker: String?,
    val principal: Long?,
    val evaluation: Long,
    val purchaseDate: LocalDate?,
    val memo: String?,
    val createdAt: LocalDateTime
) {
    companion object {
        fun from(entity: HouseholdHoldingHistory) = HouseholdHoldingHistoryResponse(
            id = entity.id,
            action = entity.action,
            kind = entity.kind,
            owner = entity.owner,
            name = entity.name,
            broker = entity.broker,
            principal = entity.principal,
            evaluation = entity.evaluation,
            purchaseDate = entity.purchaseDate,
            memo = entity.memo,
            createdAt = entity.createdAt
        )
    }
}
