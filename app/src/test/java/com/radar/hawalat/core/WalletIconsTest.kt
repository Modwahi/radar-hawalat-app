package com.radar.hawalat.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WalletIconsTest {
    @Test fun smsSenders() {
        assertEquals("kuraimi", WalletIcons.keyFor("KuraimiIMB"))
        assertEquals("kuraimi", WalletIcons.keyFor("KURAIMI_IMB"))
        assertEquals("onecash", WalletIcons.keyFor("ONE Cash"))
        assertEquals("tamkeenwallet", WalletIcons.keyFor("TMBWallet"))
    }

    @Test fun arabicDisplayNames() {
        assertEquals("kuraimi", WalletIcons.keyFor("الكريمي"))
        assertEquals("floosak", WalletIcons.keyFor("فلوسك"))
        assertEquals("shilin", WalletIcons.keyFor("شلن القطيبي"))
    }

    @Test fun appLabels() {
        assertEquals("kuraimi", WalletIcons.keyFor("Kuraimi Jawal"))
        assertEquals("floosak", WalletIcons.keyFor("Floosak"))
        assertNull(WalletIcons.keyFor("Trust Wallet"))
        assertNull(WalletIcons.keyFor("EASY"))
        assertNull(WalletIcons.keyFor(""))
    }
}
