package com.ourspots.domain.household.entity

import com.ourspots.common.crypto.EncryptedLongConverter
import jakarta.persistence.Column
import jakarta.persistence.Convert
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDate
import java.time.LocalDateTime

// household_history와 같은 방식(항목 하나가 추가/수정/삭제/복구될 때마다 그 순간 값을 한 줄 스냅샷) —
// 다만 투자 현황은 투자원금/평가금액/매수일이 있어서 household_history 컬럼 구조에 안 맞아 별도 테이블로 분리.
// holding_id로 조회하면 평가금액이 시간에 따라 어떻게 바뀌어왔는지가 그대로 나옴(추이 그래프의 원천 데이터).
// append-only 로그라 소프트 삭제 없음
@Entity
@Table(name = "household_holding_history")
class HouseholdHoldingHistory(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(nullable = false)
    val holdingId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    val action: HouseholdHistoryAction,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    val kind: HouseholdHoldingKind,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    val owner: HouseholdPayer,

    @Column(nullable = false, length = 100)
    val name: String,

    @Column(length = 100)
    val broker: String? = null,

    @Convert(converter = EncryptedLongConverter::class)
    @Column(columnDefinition = "TEXT")
    val principal: Long? = null,

    @Convert(converter = EncryptedLongConverter::class)
    @Column(nullable = false, columnDefinition = "TEXT")
    val evaluation: Long,

    val purchaseDate: LocalDate? = null,

    @Column(length = 300)
    val memo: String? = null,

    @Column(nullable = false)
    val createdAt: LocalDateTime = LocalDateTime.now()
) {
    companion object {
        fun from(holding: HouseholdHolding, action: HouseholdHistoryAction) = HouseholdHoldingHistory(
            holdingId = holding.id,
            action = action,
            kind = holding.kind,
            owner = holding.owner,
            name = holding.name,
            broker = holding.broker,
            principal = holding.principal,
            evaluation = holding.evaluation,
            purchaseDate = holding.purchaseDate,
            memo = holding.memo
        )
    }
}
