package com.ourspots.domain.household.repository

import com.ourspots.domain.household.entity.HouseholdHolding
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime

interface HouseholdHoldingRepository : JpaRepository<HouseholdHolding, Long> {

    // @SQLRestriction("deleted_at IS NULL")은 네이티브 쿼리에는 적용되지 않음 → id로 삭제된 항목도 조회 가능(복구용)
    @Query("SELECT * FROM household_holdings WHERE id = :id", nativeQuery = true)
    fun findByIdIncludingDeleted(id: Long): HouseholdHolding?

    @Query(
        value = "SELECT * FROM household_holdings WHERE (:includeDeleted = true OR deleted_at IS NULL) ORDER BY owner, kind, id",
        nativeQuery = true
    )
    fun findAllForDashboard(includeDeleted: Boolean): List<HouseholdHolding>

    // 백업 "최근 3개월" 조회용 — HouseholdBudgetItemRepository.findAllIncludingDeletedSince()와 동일 패턴
    @Query("SELECT * FROM household_holdings WHERE created_at >= :cutoff ORDER BY id", nativeQuery = true)
    fun findAllIncludingDeletedSince(cutoff: LocalDateTime): List<HouseholdHolding>

    // 프론트 캐시 검증(/api/household-budget/meta)용 — JPQL이라 @SQLRestriction(deleted_at IS NULL)이 자동 적용됨
    @Query("SELECT MAX(h.updatedAt) FROM HouseholdHolding h")
    fun findMaxUpdatedAt(): LocalDateTime?
}
