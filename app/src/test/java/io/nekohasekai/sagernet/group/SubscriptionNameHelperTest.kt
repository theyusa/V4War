package io.nekohasekai.sagernet.group

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionNameHelperTest {

    @Test
    fun extractsHiddifyFragmentName() {
        assertEquals(
            "theyusa",
            SubscriptionNameHelper.suggestFromUrl(
                "https://185.157.217.124/MvabodS4K1Ei1V/a7c60bce-79c0-4442-9369-7a652b36c625/wireguard/#theyusa"
            ),
        )
        assertEquals(
            "My Server Pack",
            SubscriptionNameHelper.suggestFromUrl("https://example.com/sub#My%20Server%20Pack"),
        )
    }

    @Test
    fun extractsGithubRepoNameInsteadOfRawHost() {
        assertEquals(
            "openproxylist",
            SubscriptionNameHelper.suggestFromUrl(
                "https://raw.githubusercontent.com/roosterkid/openproxylist/refs/heads/main/V2RAY_BASE64.txt"
            ),
        )
    }

    @Test
    fun parsesContentDispositionFilename() {
        assertEquals(
            "theyusa-wireguard",
            SubscriptionNameHelper.extractFilenameFromContentDisposition(
                """attachment; filename="theyusa-wireguard.zip""""
            ),
        )
        assertEquals(
            "Hiddify TR",
            SubscriptionNameHelper.extractFilenameFromContentDisposition(
                """attachment; filename*=UTF-8''Hiddify%20TR.txt"""
            ),
        )
    }

    @Test
    fun autoRenameOnlyReplacesRawHostOrEmpty() {
        val url = "https://185.157.217.124/sub"
        assertTrue(SubscriptionNameHelper.shouldAutoRename("185.157.217.124", url, "theyusa"))
        assertTrue(SubscriptionNameHelper.shouldAutoRename("", url, "theyusa"))
        assertFalse(SubscriptionNameHelper.shouldAutoRename("My Custom Name", url, "theyusa"))
        assertFalse(SubscriptionNameHelper.shouldAutoRename("185.157.217.124", url, ""))
    }
}
