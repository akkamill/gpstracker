package com.example.gpstracker.ui.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VehicleValidatorTest {
    @Test
    fun `consumption is limited to 2 to 25 and accepts a comma`() {
        assertNull(VehicleValidator.validateConsumption("6.5"))
        assertNull(VehicleValidator.validateConsumption("6,5"))
        assertNull(VehicleValidator.validateConsumption("2"))
        assertNull(VehicleValidator.validateConsumption("25"))
        assertEquals(FieldError.ConsumptionOutOfRange, VehicleValidator.validateConsumption("1.9"))
        assertEquals(FieldError.ConsumptionOutOfRange, VehicleValidator.validateConsumption("40"))
        assertEquals(FieldError.ConsumptionOutOfRange, VehicleValidator.validateConsumption("abc"))
    }

    @Test
    fun `price is optional but must be positive when given`() {
        assertNull(VehicleValidator.validatePrice(""))
        assertNull(VehicleValidator.validatePrice("1,59"))
        assertEquals(FieldError.PriceInvalid, VehicleValidator.validatePrice("0"))
        assertEquals(FieldError.PriceInvalid, VehicleValidator.validatePrice("-1"))
        assertEquals(FieldError.PriceInvalid, VehicleValidator.validatePrice("x"))
    }

    @Test
    fun `monthly kilometres must be positive`() {
        assertNull(VehicleValidator.validateMonthlyKm("1000"))
        assertEquals(FieldError.MonthlyKmInvalid, VehicleValidator.validateMonthlyKm("0"))
        assertEquals(FieldError.MonthlyKmInvalid, VehicleValidator.validateMonthlyKm(""))
    }
}
