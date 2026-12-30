package com.captiveguard.vpn

import com.captiveguard.vpn.cloud.GoogleAccountResolver
import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleAccountResolverTest {

    @Test
    fun overrideTakesTopPriorityThenSelectedThenSortedDeviceAccounts() {
        val result = GoogleAccountResolver.buildCandidateOrder(
            overrideEmail = "Admin@Corp.com",
            selectedEmail = " Work@Gmail.com ",
            deviceAccounts = listOf("zeta@gmail.com", "alpha@gmail.com", "WORK@gmail.com", "admin@corp.com")
        )
        assertEquals(
            listOf("admin@corp.com", "work@gmail.com", "alpha@gmail.com", "zeta@gmail.com"),
            result
        )
    }

    @Test
    fun previouslySyncedAccountStaysAheadEvenWhenOtherAccountAppearsFirst() {
        val result = GoogleAccountResolver.buildCandidateOrder(
            overrideEmail = "",
            selectedEmail = "trabalho@empresa.com",
            deviceAccounts = listOf("a.pessoal@gmail.com", "trabalho@empresa.com")
        )
        assertEquals(
            listOf("trabalho@empresa.com", "a.pessoal@gmail.com"),
            result
        )
    }

    @Test
    fun emptyInputsAndBlanksProduceEmptyList() {
        val result = GoogleAccountResolver.buildCandidateOrder(
            overrideEmail = "   ",
            selectedEmail = "",
            deviceAccounts = listOf("", "  ")
        )
        assertEquals(emptyList<String>(), result)
    }
}
