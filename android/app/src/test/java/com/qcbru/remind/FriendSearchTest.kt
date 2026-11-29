package com.qcbru.remind

import org.junit.Assert.assertEquals
import org.junit.Test

class FriendSearchTest {
    @Test fun findsNamesHandlesAndNicknamesIgnoringAccentsAndCase() {
        val friend = mapOf("displayName" to "Álison Smith", "username" to "alison_1", "nickname" to "Tía")
        val cleared = friend - "nickname"
        assertEquals(listOf(friend), filterFriends(listOf(friend), "ALISON SM"))
        assertEquals(listOf(friend), filterFriends(listOf(friend), "@ALISON_1"))
        assertEquals(listOf(friend), filterFriends(listOf(friend), "TIA"))
        assertEquals(emptyList<Map<String, String>>(), filterFriends(listOf(cleared), "TIA"))
        assertEquals(listOf(cleared), filterFriends(listOf(cleared), "alison"))
    }
}
