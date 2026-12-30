package dev.at.robot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallBookTest {
    @Test fun normalizesSipAddressesAndDomains() {
        assertEquals("alex@sip.linphone.org", CallBook.normalizeSip("alex"))
        assertEquals("alex@sip.linphone.org", CallBook.normalizeSip(" sip:alex@SIP.LINPHONE.ORG "))
        assertEquals("mom@example.com", CallBook.normalizeSip("<sip:mom@example.com>;tag=123"))
        assertEquals("sip:alex@sip.linphone.org", CallBook.sipUri("alex"))
        assertEquals("", CallBook.normalizeSip("   "))
    }

    @Test fun splitsUsernameAndDomainCleanly() {
        assertEquals("echo01" to "sip.linphone.org", CallBook.splitUserAndDomain(" echo01 "))
        assertEquals("echo01" to "sip.linphone.org", CallBook.splitUserAndDomain("sip:echo01@SIP.LINPHONE.ORG"))
    }

    @Test fun findsContactsByNameAndBySip() {
        val list = listOf(
            CallBook.Contact("Alex", "alex_01@sip.linphone.org"),
            CallBook.Contact("Mom", "mom_02@sip.linphone.org")
        )
        assertEquals("alex_01@sip.linphone.org", CallBook.findContact(list, "alex")?.sip)
        assertEquals("mom_02@sip.linphone.org", CallBook.findContact(list, "mom")?.sip)
        assertEquals("alex_01@sip.linphone.org", CallBook.findContact(list, "phone")?.sip)
        assertEquals("mom_02@sip.linphone.org", CallBook.findContact(list, "call mom please")?.sip)
        assertEquals("Alex", CallBook.findBySip(list, "sip:alex_01@sip.linphone.org")?.name)
        assertEquals("Mom", CallBook.findBySip(list, "mom_02")?.name)
        assertNull(CallBook.findContact(list, "stranger"))
        assertNull(CallBook.findContact(emptyList(), "alex"))
    }

    @Test fun ignoresLegacyNtfyEntriesAndRoundTripsSipContacts() {
        val legacyAndNew = """[{"name":"Old","topic":"at-old-123"},{"name":"Alex","sip":"alex_test"}]"""
        val parsed = CallBook.parseContacts(legacyAndNew)
        assertEquals(1, parsed.size)
        assertEquals("Alex", parsed[0].name)
        assertEquals("alex_test@sip.linphone.org", parsed[0].sip)
        assertEquals(parsed, CallBook.parseContacts(CallBook.serializeContacts(parsed)))
    }

    @Test fun scalesPlaybackGainSmoothlyWithoutClipping() {
        assertEquals(0f, CallBook.playbackGainDbForPct(20), 0.01f)
        assertEquals(3.0f, CallBook.playbackGainDbForPct(80), 0.01f)
        assertEquals(4.0f, CallBook.playbackGainDbForPct(100), 0.01f)
        assertEquals(0, CallBook.callEnhancerMbForPct(20))
        assertEquals(825, CallBook.callEnhancerMbForPct(80))
        assertEquals(1100, CallBook.callEnhancerMbForPct(100))
    }
}
