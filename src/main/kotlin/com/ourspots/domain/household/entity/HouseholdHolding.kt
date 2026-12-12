package com.ourspots.domain.household.entity

import com.ourspots.common.crypto.EncryptedBigDecimalConverter
import com.ourspots.common.crypto.EncryptedLongConverter
import com.ourspots.common.util.SoftDeletable
import jakarta.persistence.Column
import jakarta.persistence.Convert
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table
import org.hibernate.annotations.SQLDelete
import org.hibernate.annotations.SQLRestriction
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

// 투자 현황 — 부부가 각자 운영하는 증권 계좌의 종목(STOCK)과 현금 대기자금(CASH, 예수금)을 한 테이블로 관리.
// 평가금액(evaluation)은 직접 입력하거나, market/symbol/quantity가 있으면 시세 갱신 때 수량 × 현재가(원화)로 자동 계산.
// 손익/수익률/보유일은 저장하지 않고 화면에서 매번 계산
@Entity
@Table(name = "household_holdings")
@SQLDelete(sql = "UPDATE household_holdings SET deleted_at = NOW() WHERE id = ?")
@SQLRestriction("deleted_at IS NULL")
class HouseholdHolding(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var kind: HouseholdHoldingKind,

    // JINWOO/CHOYOUNG만 쓰임(FAMILY는 요청 검증에서 막음) — household_budget_items.payer와 같은 enum 재사용
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var owner: HouseholdPayer,

    // CASH는 "예수금"으로 고정해서 저장(서비스에서 채움)
    @Column(nullable = false, length = 100)
    var name: String,

    @Column(length = 100)
    var broker: String? = null,

    // 시세 자동 갱신용(선택) — 셋 다 있어야 갱신 대상. market+symbol로 시세를 찾고 평가금액 = quantity × 현재가(원화).
    // 비어 있으면 평가금액을 계속 직접 입력하는 수동 종목. CASH는 항상 null
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    var market: HouseholdHoldingMarket? = null,

    @Column(length = 30)
    var symbol: String? = null,

    // 보유 수량(소수점 가능 — 소수점 매수/코인) · 평균 매입단가(원화). 유출되면 공개 시세로 자산이 계산되므로 금액처럼 암호화.
    // 투자원금 = 수량 × 평균 매입단가가 기본이지만 수수료/환율을 반영해 직접 고친 값이 principal에 저장됨
    @Convert(converter = EncryptedBigDecimalConverter::class)
    @Column(columnDefinition = "TEXT")
    var quantity: BigDecimal? = null,

    @Convert(converter = EncryptedBigDecimalConverter::class)
    @Column(columnDefinition = "TEXT")
    var avgPrice: BigDecimal? = null,

    // 투자원금(매입금액) — CASH는 null. 금액 컬럼은 가계 현황과 동일하게 AES-256-GCM 암호화
    @Convert(converter = EncryptedLongConverter::class)
    @Column(columnDefinition = "TEXT")
    var principal: Long? = null,

    // 현재 평가금액(CASH는 예수금 잔액) — 사용자가 직접 입력
    @Convert(converter = EncryptedLongConverter::class)
    @Column(nullable = false, columnDefinition = "TEXT")
    var evaluation: Long,

    // 그 종목을 처음 산 날(추가 매수해도 그대로) — 보유일(오늘 - purchaseDate)은 화면/알림에서 계산. CASH는 null
    var purchaseDate: LocalDate? = null,

    // 마지막으로 이 행을 저장한 시각 = "시세가 마지막으로 확인된 때"(화면의 갱신일, 오래되면 경고 표시).
    // 값이 그대로여도 저장 버튼을 누르면 갱신됨 — "확인했는데 그대로였다"를 표현할 수 있게 하려는 의도
    @Column(nullable = false)
    var priceUpdatedAt: LocalDateTime = LocalDateTime.now(),

    @Column(length = 300)
    var memo: String? = null,

    @Column(nullable = false, updatable = false)
    val createdAt: LocalDateTime = LocalDateTime.now(),

    @Column(nullable = false)
    var updatedAt: LocalDateTime = LocalDateTime.now(),

    override var deletedAt: LocalDateTime? = null
) : SoftDeletable {
    @PreUpdate
    fun onUpdate() {
        updatedAt = LocalDateTime.now()
    }
}
