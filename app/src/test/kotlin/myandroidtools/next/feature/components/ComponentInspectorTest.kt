package myandroidtools.next.feature.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComponentInspectorTest {

    @Test
    fun normalizeClassNameHandlesRelativeAndShortNames() {
        assertEquals(
            "com.example.app.MainActivity",
            ComponentInspector.normalizeClassName("com.example.app", ".MainActivity")
        )
        assertEquals(
            "com.example.app.MainActivity",
            ComponentInspector.normalizeClassName("com.example.app", "MainActivity")
        )
        assertEquals(
            "com.other.lib.HelperService",
            ComponentInspector.normalizeClassName("com.example.app", "com.other.lib.HelperService")
        )
    }

    @Test
    fun compareSimpleClassNamesSortsByClassNameAfterLastDot() {
        assertTrue(
            ComponentInspector.compareSimpleClassNames(
                "z.package.AlphaReceiver",
                "a.package.BetaReceiver"
            ) < 0
        )
        assertEquals(
            0,
            ComponentInspector.compareSimpleClassNames(
                "com.one.SameName",
                "com.two.SameName"
            )
        )
        assertTrue(
            ComponentInspector.compareSimpleClassNames(
                "com.example.Item",
                "com.example.ItemAdapter"
            ) < 0
        )
        assertTrue(
            ComponentInspector.compareSimpleClassNames("Alpha", "Beta") < 0
        )
    }

    @Test
    fun trimFor160StripsNonBreakingSpacesOnly() {
        assertEquals(
            "MyApp Pro",
            ComponentInspector.trimFor160("\u00A0MyApp\u00A0 Pro\u00A0")
        )
    }
}
