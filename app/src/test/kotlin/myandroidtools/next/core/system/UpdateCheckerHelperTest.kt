package myandroidtools.next.core.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerHelperTest {

    @Test
    fun newerCoreVersionReturnsTrue() {
        assertTrue(UpdateCheckerHelper.isVersionNewer("2.0.1", "2.0.0"))
        assertTrue(UpdateCheckerHelper.isVersionNewer("v2.1.0", "2.0.9"))
        assertTrue(UpdateCheckerHelper.isVersionNewer("2.0.0.1", "2.0"))
    }

    @Test
    fun equalOrOlderVersionReturnsFalse() {
        assertFalse(UpdateCheckerHelper.isVersionNewer("2.0.0", "2.0.0"))
        assertFalse(UpdateCheckerHelper.isVersionNewer("v2.0", "2.0.0"))
        assertFalse(UpdateCheckerHelper.isVersionNewer("1.9.9", "2.0.0"))
    }

    @Test
    fun preReleaseRulesFollowSemVer() {
        assertTrue(UpdateCheckerHelper.isVersionNewer("2.0.0", "2.0.0-rc.1"))
        assertFalse(UpdateCheckerHelper.isVersionNewer("2.0.0-rc.1", "2.0.0"))
        assertTrue(UpdateCheckerHelper.isVersionNewer("2.0.0-alpha.10", "2.0.0-alpha.2"))
        assertTrue(UpdateCheckerHelper.isVersionNewer("2.0.0-beta", "2.0.0-alpha.9"))
        assertTrue(UpdateCheckerHelper.isVersionNewer("2.0.0-1.alpha", "2.0.0-1"))
    }

    @Test
    fun ignoresBuildMetadataAndRejectsInvalidVersions() {
        assertFalse(UpdateCheckerHelper.isVersionNewer("2.0.0+20261223", "2.0.0+20261222"))
        assertFalse(UpdateCheckerHelper.isVersionNewer("", "2.0.0"))
        assertFalse(UpdateCheckerHelper.isVersionNewer("2.0.x", "2.0.0"))
        assertFalse(UpdateCheckerHelper.isVersionNewer("2.0.1", "invalid"))
    }
}
