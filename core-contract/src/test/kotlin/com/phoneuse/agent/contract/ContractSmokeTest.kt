package com.phoneuse.agent.contract

import org.junit.Assert.assertEquals
import org.junit.Test

class ContractSmokeTest {
    @Test
    fun smokeMarkerMatchesProjectCoordinates() {
        assertEquals("com.phoneuse.agent", ContractSmokeMarker.PACKAGE_NAME)
        assertEquals("M0", ContractSmokeMarker.MILESTONE)
    }
}
