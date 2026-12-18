package com.ourspots.domain.household.repository

import com.ourspots.domain.household.entity.HouseholdHistoryAction
import com.ourspots.domain.household.entity.HouseholdHoldingHistory
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

interface HouseholdHoldingHistoryRepository : JpaRepository<HouseholdHoldingHistory, Long> {

    // 최신순 — 이력 화면은 pageable로 최근 N개만 가져옴
    @Query("SELECT h FROM HouseholdHoldingHistory h WHERE h.holdingId = :holdingId ORDER BY h.createdAt DESC")
    fun findByHoldingId(holdingId: Long, pageable: Pageable): List<HouseholdHoldingHistory>

    // 시세 갱신 이력을 같은 날 마지막 것 하나로 합치기 위해 오늘 이미 남은 같은 종류 이력을 지움 — 시세 갱신은 DB 트랜잭션 밖에서
    // 실행되므로 이 메서드가 자기 트랜잭션을 가져야 함
    @Modifying
    @Transactional
    @Query("DELETE FROM HouseholdHoldingHistory h WHERE h.holdingId = :holdingId AND h.action = :action AND h.createdAt >= :since")
    fun deleteByHoldingIdAndActionSince(holdingId: Long, action: HouseholdHistoryAction, since: LocalDateTime): Int

    // 보관 기간이 지난 이력 정리 — 종목 하나씩 갱신할 때 그 종목 것만 지움(holding_id 인덱스를 탐)
    @Modifying
    @Transactional
    @Query("DELETE FROM HouseholdHoldingHistory h WHERE h.holdingId = :holdingId AND h.createdAt < :cutoff")
    fun deleteOlderThan(holdingId: Long, cutoff: LocalDateTime): Int

    // 백업 "최근 3개월" 조회용 — append-only 로그라 소프트 삭제 개념이 없어서 HouseholdHistoryRepository.findAllSince()와 동일 패턴
    @Query("SELECT h FROM HouseholdHoldingHistory h WHERE h.createdAt >= :cutoff ORDER BY h.id DESC")
    fun findAllSince(cutoff: LocalDateTime): List<HouseholdHoldingHistory>
}
