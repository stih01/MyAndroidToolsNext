package myandroidtools.next.feature.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessPsParsingTest {

    @Test
    fun mainPatternParsesStandardMiuiPsLine() {
        val line = "u0_a53    706   247   876068 10592 __skb_recv 00000000 S com.mipay.wallet"
        val matcher = ProcessFragment.PS_MAIN_PATTERN.matcher(line)

        assertTrue(matcher.matches())
        assertEquals("53", matcher.group(1))
        assertEquals("706", matcher.group(2))
        assertEquals("10592", matcher.group(3))
        assertEquals("com.mipay.wallet", matcher.group(4))
    }

    @Test
    fun mainPatternParsesLineWithOptionalAdjColumn() {
        val line = "u0_a92    1909  -900  796   1937456 141844 SyS_epoll_ 7f9a1da9b4 S com.touchtype.swiftkey:remote"
        val matcher = ProcessFragment.PS_MAIN_PATTERN.matcher(line)

        assertTrue(matcher.matches())
        assertEquals("92", matcher.group(1))
        assertEquals("1909", matcher.group(2))
        assertEquals("141844", matcher.group(3))
        assertEquals("com.touchtype.swiftkey:remote", matcher.group(4))
    }

    @Test
    fun mainPatternIgnoresHeaderAndRootProcesses() {
        assertFalse(ProcessFragment.PS_MAIN_PATTERN.matcher("USER     PID   PPID  VSIZE  RSS   WCHAN    PC        NAME").matches())
        assertFalse(ProcessFragment.PS_MAIN_PATTERN.matcher("root      1     0     12345  678   SyS_epoll_ 00000000 S /init").matches())
        assertFalse(ProcessFragment.PS_MAIN_PATTERN.matcher("radio     3371  1     100000 124200 binder_thread 00000000 S .qtidataservices").matches())
    }

    @Test
    fun busyboxPatternParsesFallbackLine() {
        val line = " 1688 1000       0:00 {otion.superuser} com.genymotion.superuser"
        val matcher = ProcessFragment.PS_BUSYBOX_PATTERN.matcher(line)

        assertTrue(matcher.matches())
        assertEquals("1688", matcher.group(1))
        assertEquals("1000", matcher.group(2))
        assertEquals("com.genymotion.superuser", matcher.group(3))
    }

    @Test
    fun resolvePkgNameStripsProcessSuffixAfterColon() {
        assertEquals("com.example.app", ProcessFragment.resolvePkgName("com.example.app:remote"))
        assertEquals("com.example.app", ProcessFragment.resolvePkgName("com.example.app:push:v2"))
        assertEquals("com.example.app", ProcessFragment.resolvePkgName("com.example.app"))
        assertEquals(".qtidataservices", ProcessFragment.resolvePkgName(".qtidataservices"))
    }
}
