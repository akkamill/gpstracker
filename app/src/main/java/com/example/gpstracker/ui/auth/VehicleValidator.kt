package com.example.gpstracker.ui.auth

import com.example.gpstracker.data.estimate.parseDecimal

/** What is wrong with a form field. View models turn these into texts. */
enum class FieldError {
    ConsumptionOutOfRange,
    PriceInvalid,
    MonthlyKmInvalid,
}

/** Validation for the vehicle form. Decimals accept both "6.5" and "6,5". */
object VehicleValidator {
    const val MIN_CONSUMPTION = 2.0
    const val MAX_CONSUMPTION = 25.0
    private const val MAX_PRICE = 10.0

    fun validateConsumption(text: String): FieldError? {
        val value = parseDecimal(text)
        return if (value != null && value in MIN_CONSUMPTION..MAX_CONSUMPTION) null else FieldError.ConsumptionOutOfRange
    }

    /** The price is optional: empty is fine and simply hides money values. */
    fun validatePrice(text: String): FieldError? {
        if (text.isBlank()) return null
        val value = parseDecimal(text)
        return if (value != null && value > 0.0 && value <= MAX_PRICE) null else FieldError.PriceInvalid
    }

    fun validateMonthlyKm(text: String): FieldError? {
        val value = parseDecimal(text)
        return if (value != null && value > 0.0) null else FieldError.MonthlyKmInvalid
    }
}
