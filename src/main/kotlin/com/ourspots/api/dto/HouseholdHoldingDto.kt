package com.ourspots.api.dto

import com.ourspots.domain.household.entity.HouseholdHistoryAction
import com.ourspots.domain.household.entity.HouseholdHolding
import com.ourspots.domain.household.entity.HouseholdHoldingHistory
import com.ourspots.domain.household.entity.HouseholdHoldingKind
import com.ourspots.domain.household.entity.HouseholdPayer
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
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
    @field:Size(max = 300) val memo: String? = null
) {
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
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
            deletedAt = entity.deletedAt
        )
    }
}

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
