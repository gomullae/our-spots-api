package com.ourspots.common.crypto

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class EncryptedBigDecimalConverterTest {

    private val key = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
    private val converter = EncryptedBigDecimalConverter(key)

    @Test
    fun convert_whenFractionalQuantity_shouldRoundTripExactly() {
        val encrypted = converter.convertToDatabaseColumn(BigDecimal("0.35"))

        assertEquals(BigDecimal("0.35"), converter.convertToEntityAttribute(encrypted))
    }

    @Test
    fun convert_shouldNotExposePlaintextAndShouldUseRandomIv() {
        val first = converter.convertToDatabaseColumn(BigDecimal("12.5"))!!
        val second = converter.convertToDatabaseColumn(BigDecimal("12.5"))!!

        assertFalse(first.contains("12.5"))
        assertNotEquals(first, second)
    }

    @Test
    fun convert_whenNull_shouldStayNull() {
        assertNull(converter.convertToDatabaseColumn(null))
        assertNull(converter.convertToEntityAttribute(null))
        assertNull(converter.convertToEntityAttribute(""))
    }

    @Test
    fun convertToEntityAttribute_whenCorruptedData_shouldThrowFixedMessage() {
        val ex = assertThrows<IllegalStateException> { converter.convertToEntityAttribute("not-valid-ciphertext") }

        assertEquals("가계 현황 금액 복호화에 실패했습니다.", ex.message)
    }

    @Test
    fun convert_shouldBeCompatibleWithLongConverterKey() {
        // 같은 키를 쓰므로 Long 컨버터로 암호화한 값도 숫자로 읽혀야 함(백업 복구 시 호환)
        val encryptedByLong = EncryptedLongConverter(key).convertToDatabaseColumn(1_500_000L)

        assertEquals(0, BigDecimal(1_500_000L).compareTo(converter.convertToEntityAttribute(encryptedByLong)))
    }
}
