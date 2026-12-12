package com.ourspots.common.crypto

import jakarta.persistence.AttributeConverter
import jakarta.persistence.Converter
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.math.BigDecimal

// 투자 현황의 보유 수량/평균 매입단가처럼 소수가 필요한 값용 — 암호화 방식과 키는 EncryptedLongConverter와 동일
// (수량이 유출되면 공개 시세만으로 자산이 계산되므로 금액과 똑같이 취급)
@Component
@Converter(autoApply = false)
class EncryptedBigDecimalConverter(
    @Value("\${app.household.encryption-key}") encryptionKeyBase64: String
) : AttributeConverter<BigDecimal, String> {

    // 다른 빈을 주입받지 않고 같은 키로 직접 만듦 — Hibernate가 컨버터를 빈 컨테이너로 생성할 때(@DataJpaTest 슬라이스처럼
    // @Component가 스캔되지 않는 환경 포함) 다른 컨버터 빈이 없어도 생성되도록
    private val longConverter = EncryptedLongConverter(encryptionKeyBase64)

    override fun convertToDatabaseColumn(attribute: BigDecimal?): String? =
        attribute?.let { longConverter.encrypt(it.toPlainString()) }

    override fun convertToEntityAttribute(dbData: String?): BigDecimal? {
        if (dbData.isNullOrBlank()) return null
        // 복호화 실패 메시지에 평문 조각이 실리지 않도록 숫자 변환 실패도 고정 메시지로 통일
        return try {
            BigDecimal(longConverter.decrypt(dbData))
        } catch (e: Exception) {
            throw IllegalStateException("가계 현황 금액 복호화에 실패했습니다.")
        }
    }
}
