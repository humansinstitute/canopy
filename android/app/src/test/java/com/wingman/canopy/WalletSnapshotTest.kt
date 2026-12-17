package com.wingman.canopy

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WalletSnapshotTest {
    @Test fun balanceAndEmptyHistoryHaveIndependentTimes() {
        val balance = WalletSnapshot(0L, 123)
        val history = WalletSnapshot(emptyList<WalletTransaction>(), 124)
        assertEquals(balance, WalletPanel.Balance.parse(WalletPanel.Balance.serialize(balance)))
        assertEquals(history, WalletPanel.History.parse(WalletPanel.History.serialize(history)))
        assertThrows(Exception::class.java) { WalletPanel.Balance.parse(WalletPanel.History.serialize(history)) }
    }

    @Test fun onlyBoundedDisplayFieldsSurvive() {
        val raw = JSONObject("""{"transactions":[{"type":"outgoing","amount":123,"created_at":321,
            "state":"failed","fees_paid":0,"preimage":"sensitive","description":"sensitive",
            "invoice":"sensitive","metadata":"sensitive"}]}""")
        val row = walletHistory(raw).single()
        val json = WalletPanel.History.serialize(WalletSnapshot(List(40) { row }, 1234))
        assertFalse(json.contains("sensitive"))
        assertEquals(WalletSnapshot(List(HISTORY_LIMIT) { row }, 1234), WalletPanel.History.parse(json))
    }
}
