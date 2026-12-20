package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.outbound.types.ByeDpi
import io.nekohasekai.sagernet.ui.profiles.cardAddress
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileCardTest {
    @Test fun unnamedByeDpiShowsArgumentsEvenWhenServerAddressesAreHidden() {
        val profile = ProxyEntity().putOutbound(ByeDpi().apply { args = " -o1 -s4 -s6 -a1 " })
        assertEquals("-o1 -s4 -s6 -a1", profile.cardAddress(brief = false, showAddress = false))
        assertEquals("", profile.cardAddress(brief = true, showAddress = true))
    }

    @Test fun emptyStrategyDoesNotRepeatTheProtocolLabel() {
        val profile = ProxyEntity().putOutbound(ByeDpi())
        assertEquals("", profile.cardAddress(brief = false, showAddress = true))
    }
}
