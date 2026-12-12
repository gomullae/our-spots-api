package com.ourspots.domain.household.controller

import com.ourspots.api.dto.HoldingPriceRefreshResponse
import com.ourspots.api.dto.HoldingQuoteResponse
import com.ourspots.api.dto.HouseholdBudgetItemRequest
import com.ourspots.api.dto.HouseholdBudgetItemResponse
import com.ourspots.api.dto.HouseholdBudgetMetaResponse
import com.ourspots.api.dto.HouseholdBudgetOverviewResponse
import com.ourspots.api.dto.HouseholdHoldingHistoryResponse
import com.ourspots.api.dto.HouseholdHoldingRequest
import com.ourspots.api.dto.HouseholdHoldingResponse
import com.ourspots.api.dto.HouseholdHistoryResponse
import com.ourspots.api.dto.HouseholdIncomeRequest
import com.ourspots.api.dto.HouseholdIncomeResponse
import com.ourspots.common.response.ApiResponse
import com.ourspots.domain.household.entity.HouseholdHoldingMarket
import com.ourspots.domain.household.service.HouseholdBudgetService
import com.ourspots.domain.household.service.HouseholdHoldingService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// 전부 관리자 전용(AdminOnlyInterceptor, WebMvcConfig 참고) — 가계부보다도 민감한 데이터(순자산/급여)라
// 동일한 보안 경계 안에 두되, 금액 자체는 DB에 암호화 저장(EncryptedLongConverter)까지 추가함
@RestController
@RequestMapping("/api/household-budget")
class HouseholdBudgetController(
    private val householdBudgetService: HouseholdBudgetService,
    private val householdHoldingService: HouseholdHoldingService
) {

    // 투자 현황(holdings)은 별도 서비스가 담당하지만 대시보드 한 화면에서 같이 보여주므로 응답에서 합쳐서 내려줌
    @GetMapping
    fun getOverview(@RequestParam(defaultValue = "false") includeDeleted: Boolean): ApiResponse<HouseholdBudgetOverviewResponse> =
        ApiResponse.success(
            householdBudgetService.getOverview(includeDeleted)
                .copy(holdings = householdHoldingService.getHoldings(includeDeleted))
        )

    // 프론트 localStorage 캐시 검증용 — WeightController의 /meta와 동일 패턴. 수입+예산 항목+투자 현황을 합쳐서
    // 하나의 count/lastModified로 응답(화면이 셋을 한 캐시로 묶어 쓰므로 어느 하나만 바뀌어도 캐시가 무효화돼야 함)
    @GetMapping("/meta")
    fun getMeta(): ApiResponse<HouseholdBudgetMetaResponse> {
        val budget = householdBudgetService.getMeta()
        val holdings = householdHoldingService.getMeta()
        return ApiResponse.success(
            HouseholdBudgetMetaResponse(
                count = budget.count + holdings.count,
                lastModified = listOfNotNull(budget.lastModified, holdings.lastModified).maxOrNull()
            )
        )
    }

    @PostMapping("/incomes")
    @ResponseStatus(HttpStatus.CREATED)
    fun createIncome(@Valid @RequestBody request: HouseholdIncomeRequest): ApiResponse<HouseholdIncomeResponse> =
        ApiResponse.success(householdBudgetService.createIncome(request))

    @PutMapping("/incomes/{id}")
    fun updateIncome(@PathVariable id: Long, @Valid @RequestBody request: HouseholdIncomeRequest): ApiResponse<HouseholdIncomeResponse> =
        ApiResponse.success(householdBudgetService.updateIncome(id, request))

    @DeleteMapping("/incomes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteIncome(@PathVariable id: Long) {
        householdBudgetService.deleteIncome(id)
    }

    @PostMapping("/incomes/{id}/restore")
    fun restoreIncome(@PathVariable id: Long): ApiResponse<HouseholdIncomeResponse> =
        ApiResponse.success(householdBudgetService.restoreIncome(id))

    @GetMapping("/incomes/{id}/history")
    fun getIncomeHistory(@PathVariable id: Long): ApiResponse<List<HouseholdHistoryResponse>> =
        ApiResponse.success(householdBudgetService.getIncomeHistory(id))

    @PostMapping("/items")
    @ResponseStatus(HttpStatus.CREATED)
    fun createItem(@Valid @RequestBody request: HouseholdBudgetItemRequest): ApiResponse<HouseholdBudgetItemResponse> =
        ApiResponse.success(householdBudgetService.createItem(request))

    @PutMapping("/items/{id}")
    fun updateItem(@PathVariable id: Long, @Valid @RequestBody request: HouseholdBudgetItemRequest): ApiResponse<HouseholdBudgetItemResponse> =
        ApiResponse.success(householdBudgetService.updateItem(id, request))

    @DeleteMapping("/items/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteItem(@PathVariable id: Long) {
        householdBudgetService.deleteItem(id)
    }

    @PostMapping("/items/{id}/restore")
    fun restoreItem(@PathVariable id: Long): ApiResponse<HouseholdBudgetItemResponse> =
        ApiResponse.success(householdBudgetService.restoreItem(id))

    @GetMapping("/items/{id}/history")
    fun getItemHistory(@PathVariable id: Long): ApiResponse<List<HouseholdHistoryResponse>> =
        ApiResponse.success(householdBudgetService.getItemHistory(id))

    // ===== 투자 현황(증권 계좌 종목/예수금) =====

    @PostMapping("/holdings")
    @ResponseStatus(HttpStatus.CREATED)
    fun createHolding(@Valid @RequestBody request: HouseholdHoldingRequest): ApiResponse<HouseholdHoldingResponse> =
        ApiResponse.success(householdHoldingService.create(request))

    @PutMapping("/holdings/{id}")
    fun updateHolding(@PathVariable id: Long, @Valid @RequestBody request: HouseholdHoldingRequest): ApiResponse<HouseholdHoldingResponse> =
        ApiResponse.success(householdHoldingService.update(id, request))

    @DeleteMapping("/holdings/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteHolding(@PathVariable id: Long) {
        householdHoldingService.delete(id)
    }

    @PostMapping("/holdings/{id}/restore")
    fun restoreHolding(@PathVariable id: Long): ApiResponse<HouseholdHoldingResponse> =
        ApiResponse.success(householdHoldingService.restore(id))

    @GetMapping("/holdings/{id}/history")
    fun getHoldingHistory(@PathVariable id: Long): ApiResponse<List<HouseholdHoldingHistoryResponse>> =
        ApiResponse.success(householdHoldingService.getHistory(id))

    // 폼에서 저장 전에 시장/코드가 맞는지 확인하는 용도 — 원화 환산 현재가 반환
    @GetMapping("/holdings/quote")
    fun quoteHolding(@RequestParam market: HouseholdHoldingMarket, @RequestParam symbol: String): ApiResponse<HoldingQuoteResponse> =
        ApiResponse.success(householdHoldingService.quote(market, symbol))

    // 종목 하나의 평가금액을 수량 × 현재가로 갱신 — 화면이 대상 종목마다 순서대로 호출(진행률 표시용)
    @PostMapping("/holdings/{id}/refresh-price")
    fun refreshHoldingPrice(@PathVariable id: Long): ApiResponse<HoldingPriceRefreshResponse> =
        ApiResponse.success(householdHoldingService.refreshPrice(id))

    // 투자 현황 요약을 텔레그램(가계부 그룹)으로 전송 — 가계부 주간 정산처럼 관리자가 직접 눌렀을 때만 발송
    @PostMapping("/holdings/send-summary")
    fun sendHoldingSummary(): ApiResponse<Unit> {
        householdHoldingService.sendSummary()
        return ApiResponse.success(Unit)
    }
}
