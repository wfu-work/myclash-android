package com.myclash.android.core

import com.myclash.android.common.model.RoutingMode
import com.myclash.android.common.model.UserAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreContractTest {

    @Test
    fun `CoreWireCodec encodes UserAction to Go ActionRequest JSON format`() {
        val selectJson = CoreWireCodec.encodeAction(
            UserAction.SelectProxy(groupName = "节点选择", nodeName = "香港 01 · IEPL")
        )
        assertTrue(selectJson.contains("\"type\":\"select_proxy\""))
        assertTrue(selectJson.contains("\"groupName\":\"节点选择\""))
        assertTrue(selectJson.contains("\"nodeName\":\"香港 01 · IEPL\""))

        val modeJson = CoreWireCodec.encodeAction(UserAction.SetRoutingMode(RoutingMode.GLOBAL))
        assertTrue(modeJson.contains("\"type\":\"set_routing_mode\""))
        assertTrue(modeJson.contains("\"mode\":\"global\""))

        val importJson = CoreWireCodec.encodeAction(
            UserAction.ImportRemoteProfile(name = "Main", url = "https://sub.example.com/clash.yaml")
        )
        assertTrue(importJson.contains("\"type\":\"import_remote_profile\""))
        assertTrue(importJson.contains("\"url\":\"https://sub.example.com/clash.yaml\""))
    }

    @Test
    fun `CoreWireCodec decodes Go CoreSnapshot JSON into typed models`() {
        val raw = """
            {
              "running": true,
              "tunActive": true,
              "activeProfileId": "p1",
              "profiles": [
                {
                  "id": "p1",
                  "name": "主力订阅",
                  "url": "https://sub.example.com/clash.yaml",
                  "isRemote": true,
                  "updatedAtEpochMs": 1735100000000,
                  "usedUploadBytes": 1024,
                  "usedDownloadBytes": 2048,
                  "totalQuotaBytes": 10000,
                  "expireEpochSec": 1893456000,
                  "proxyCount": 12,
                  "groupCount": 3,
                  "ruleCount": 120,
                  "lastError": ""
                }
              ],
              "proxyGroups": [
                {
                  "name": "节点选择",
                  "type": "Selector",
                  "selectedNode": "香港 01 · IEPL",
                  "isTesting": false,
                  "nodes": [
                    {
                      "name": "香港 01 · IEPL",
                      "protocol": "VLESS",
                      "regionCode": "HK",
                      "cityLabel": "Hong Kong",
                      "latitude": 22.32,
                      "longitude": 114.17,
                      "delayMs": 28,
                      "isFavorite": true
                    }
                  ]
                }
              ],
              "connections": [
                {
                  "id": "c-1",
                  "network": "TCP",
                  "sourceIpPort": "172.19.0.1:52314",
                  "host": "api.github.com",
                  "destinationPort": 443,
                  "destinationIp": "140.82.114.6",
                  "rule": "GEOSITE(github)",
                  "chains": ["香港 01 · IEPL", "节点选择"],
                  "uploadBytes": 4096,
                  "downloadBytes": 32768,
                  "startEpochMs": 1735100005000,
                  "uid": 10245
                }
              ],
              "logs": [
                {
                  "id": 1,
                  "timestampMs": 1735100001000,
                  "level": "INFO",
                  "category": "core",
                  "message": "Mihomo started"
                }
              ],
              "vaultLocked": false,
              "errorBanner": "",
              "goHeapBytes": 16777216
            }
        """.trimIndent()

        val decoded = CoreWireCodec.decodeSnapshot(raw)
        assertTrue(decoded.running)
        assertTrue(decoded.tunActive)
        assertEquals("p1", decoded.activeProfileId)
        assertEquals(1, decoded.profiles.size)
        assertEquals("香港 01 · IEPL", decoded.proxyGroups.first().selectedNode)
        assertEquals(28, decoded.proxyGroups.first().nodes.first().delayMs)
        assertEquals(10245, decoded.connections.first().uid)
        assertEquals(16777216L, decoded.goHeapBytes)
    }

    @Test
    fun `CoreWireCodec UTF-8 ByteArray marshaling preserves 4-byte Emoji node names without Modified-UTF8 corruption`() {
        val emojiNode = "🇭🇰 香港 01 · 🚀 IEPL"
        val utf8Action = CoreWireCodec.encodeActionUtf8(
            UserAction.SelectProxy(groupName = "🌐 节点选择", nodeName = emojiNode)
        )
        // Standard UTF-8 encodes 🇭 (U+1F1ED) with 4-byte sequence starting with 0xF0
        assertTrue("Expected raw 4-byte UTF-8 0xF0 lead byte", utf8Action.any { it == 0xF0.toByte() })

        val emojiSnapJson = """
            {
              "running": true,
              "activeProfileId": "p1",
              "proxyGroups": [
                {
                  "name": "🌐 节点选择",
                  "type": "Selector",
                  "selectedNode": "$emojiNode",
                  "nodes": [
                    { "name": "$emojiNode", "protocol": "VLESS", "regionCode": "HK", "delayMs": 22 }
                  ]
                }
              ]
            }
        """.trimIndent().encodeToByteArray()

        val decoded = CoreWireCodec.decodeSnapshotUtf8(emojiSnapJson)
        assertEquals(emojiNode, decoded.proxyGroups.first().selectedNode)
    }

    @Test
    fun `legacy null lists retain imported profiles and vault errors`() {
        val raw = """{"running":false,"activeProfileId":"p1","profiles":[{"id":"p1","name":"Local"}],
            "proxyGroups":null,"connections":null,"logs":null,"vaultLocked":true,"errorBanner":"locked"}"""
        val decoded = CoreWireCodec.decodeSnapshotUtf8(raw.encodeToByteArray())
        assertEquals("p1", decoded.profiles.single().id)
        assertTrue(decoded.connections.isEmpty() && decoded.proxyGroups.isEmpty() && decoded.logs.isEmpty())
        assertTrue(decoded.vaultLocked)
        assertEquals("locked", decoded.errorBanner)
    }

    @Test
    fun `legacy null proxy chain keeps its active connection`() {
        val raw = """{"running":true,"connections":[
            {"id":"conn","network":"TCP","host":"localhost","rule":"MATCH","chains":null}
        ]}"""
        val connection = CoreWireCodec.decodeSnapshot(raw).connections.single()
        assertEquals("conn", connection.id)
        assertTrue(connection.chains.isEmpty())
    }

    @Test
    fun `malformed snapshots must not masquerade as empty state`() {
        for (payload in listOf("", "{", "{}", """{"running":true,"profiles":"oops"}""")) {
            assertTrue(runCatching { CoreWireCodec.decodeSnapshotUtf8(payload.encodeToByteArray()) }.isFailure)
        }
    }

    @Test
    fun lightweightPulseRequiresCountsAndPreserves64BitUidTraffic() {
        val raw = """{"connectionCount":2,"logCount":0,"goHeapBytes":42,"counters":[
            {"id":"a","uid":10001,"uploadBytes":8589934592,"downloadBytes":10,"startEpochMs":33}]}"""
        val pulse = CoreWireCodec.decodePulse(raw.encodeToByteArray())
        assertEquals(2, pulse.connectionCount)
        assertEquals(1L shl 33, pulse.counters.single().uploadBytes)
        assertTrue(pulse.connections.isEmpty() && pulse.logs.isEmpty())
        assertTrue(runCatching { CoreWireCodec.decodePulse("{}".encodeToByteArray()) }.isFailure)
    }
}
