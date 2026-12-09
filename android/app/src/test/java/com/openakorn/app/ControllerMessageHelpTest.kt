package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControllerMessageHelpTest {
    @Test
    fun mapsOnlyManualListedAutoKamadoCodes() {
        assertEquals(R.string.controller_message_erh_help, ControllerMessageHelp.resourceId("ErH"))
        assertEquals(R.string.controller_message_erp_help, ControllerMessageHelp.resourceId("ErP"))
        assertEquals(R.string.controller_message_erf_help, ControllerMessageHelp.resourceId("ErF"))
        assertNull(ControllerMessageHelp.resourceId("ErU"))
        assertNull(ControllerMessageHelp.resourceId(null))
    }
}
