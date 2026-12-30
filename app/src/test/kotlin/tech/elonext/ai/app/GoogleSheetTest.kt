package tech.elonext.ai.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Google uses one and the same exception for "the owner closed the sheet" and "I refuse this app". Only the first is a choice. */
class GoogleSheetTest {
    @Test fun aRefusalIsNeverCalledAChoiceOfTheOwner() {
        for (m in listOf("[16] Account reauth failed.", "[28444] Developer console is not set up correctly.", "[10] erro", "Caller has been temporarily blocked due to too many canceled sign-in prompts."))
            assertTrue(m, GoogleSheet.refused(m))
    }

    @Test fun closingTheSheetStaysACancellation() {
        for (m in listOf(null, "", "activity is cancelled by the user.", "[16] Cancelled by user.", "The user canceled the flow"))
            assertFalse(m, GoogleSheet.refused(m))
    }
}
