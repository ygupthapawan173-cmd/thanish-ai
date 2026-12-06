package com.example

import com.example.ai.OfflineUnitConverter
import org.junit.Assert.*
import org.junit.Test

class BudgetDependencyTest {
    @Test fun convertsWithoutNetwork() {
        assertEquals("1 kg ≈ 1000 g", OfflineUnitConverter.convert("1 kg లోకి g"))
        assertNull(OfflineUnitConverter.convert("1 kg to km"))
    }
}
