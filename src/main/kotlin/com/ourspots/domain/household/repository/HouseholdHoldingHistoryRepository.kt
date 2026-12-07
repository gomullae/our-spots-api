package com.ourspots.domain.household.repository

import com.ourspots.domain.household.entity.HouseholdHoldingHistory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime

interface HouseholdHoldingHistoryRepository : JpaRepository<HouseholdHoldingHistory, Long> {

    @Query("SELECT h FROM HouseholdHoldingHistory h WHERE h.holdingId = :holdingId ORDER BY h.createdAt DESC")
    fun findByHoldingId(holdingId: Long): List<HouseholdHoldingHistory>

    // 백업 "최근 3개월" 조회용 — append-only 로그라 소프트 삭제 개념이 없어서 HouseholdHistoryRepository.findAllSince()와 동일 패턴
    @Query("SELECT h FROM HouseholdHoldingHistory h WHERE h.createdAt >= :cutoff ORDER BY h.id DESC")
    fun findAllSince(cutoff: LocalDateTime): List<HouseholdHoldingHistory>
}
