package com.aarush.vole

import com.aarush.vole.tools.UiTreeAnalyzer
import com.aarush.vole.tools.UiWindowBundle
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class WhatsAppReplayTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun loadFixture(name: String): UiWindowBundle {
        val raw = javaClass.classLoader!!.getResourceAsStream("fixtures/whatsapp/$name")!!.bufferedReader().readText()
        return json.decodeFromString(raw)
    }

    @Test
    fun excludesOverlayAndSelectsWhatsAppChatList() {
        val bundle = loadFixture("01_chat_list.json")
        val snap = UiTreeAnalyzer.buildCompactSnapshot(bundle.windows)
        assertEquals("com.whatsapp", snap.appPackage)
        assertFalse(snap.imeVisible)
        assertTrue(snap.text.startsWith("APP: com.whatsapp | IME_VISIBLE: false |"))
        assertFalse(snap.text.contains("hud_stop"))
        assertFalse(snap.text.contains("Reading screen"))

        val byText = UiTreeAnalyzer.resolveTarget("Mom", snap.nodeMap)
        assertNotNull(byText)
        assertEquals("Mom", byText!!.text)

        val byIdx = UiTreeAnalyzer.resolveTarget("#${byText.index}", snap.nodeMap)
        assertEquals(byText.index, byIdx?.index)
    }

    @Test
    fun ignoresImeWindowAndDetectsImeOcclusion() {
        val bundle = loadFixture("02_search_with_ime.json")
        val snap = UiTreeAnalyzer.buildCompactSnapshot(bundle.windows)
        assertEquals("com.whatsapp", snap.appPackage)
        assertTrue(snap.imeVisible)
        assertEquals(1520, snap.imeTopY)
        assertFalse(snap.text.contains("text=\"q\""))
        assertFalse(snap.text.contains("text=\"Send\""))

        val occluded = UiTreeAnalyzer.resolveTarget("Archived", snap.nodeMap)
        assertNotNull(occluded)
        assertTrue(UiTreeAnalyzer.isOccludedByIme(occluded!!.bounds, snap.imeVisible, snap.imeTopY))

        val searchBox = UiTreeAnalyzer.resolveTarget("search_input", snap.nodeMap)
        assertNotNull(searchBox)
        assertFalse(UiTreeAnalyzer.isOccludedByIme(searchBox!!.bounds, snap.imeVisible, snap.imeTopY))
    }

    @Test
    fun findsEditableFallbackWhenFocusInputIsNullAndVerifiesReadBack() {
        val bundle = loadFixture("04_typing_with_ime.json")
        val snap = UiTreeAnalyzer.buildCompactSnapshot(bundle.windows)
        assertTrue(snap.imeVisible)
        assertEquals(1480, snap.imeTopY)
        assertNull(snap.focusedIdx)

        val editable = UiTreeAnalyzer.findEditableFallback(snap.nodeMap)
        assertNotNull(editable)
        assertEquals("entry", editable!!.viewId.substringAfter(":id/"))

        assertFalse(UiTreeAnalyzer.verifyTypedText(readBack = "", expected = "On my way home"))
        assertTrue(UiTreeAnalyzer.verifyTypedText(readBack = "On my way home", expected = "On my way home"))
    }

    @Test
    fun resolvesDraftReadySendAndComputesSafeTapPoint() {
        val opened = loadFixture("03_chat_opened.json")
        val openedSnap = UiTreeAnalyzer.buildCompactSnapshot(opened.windows)
        assertNotNull(UiTreeAnalyzer.resolveTarget("entry", openedSnap.nodeMap))

        val ready = loadFixture("05_draft_ready_send.json")
        val readySnap = UiTreeAnalyzer.buildCompactSnapshot(ready.windows)
        val sendNode = UiTreeAnalyzer.resolveTarget("Send", readySnap.nodeMap)
        assertNotNull(sendNode)
        val (tx, ty) = UiTreeAnalyzer.computeSafeTapPoint(sendNode!!.bounds, emptyList())
        assertTrue(tx in sendNode.bounds.left..sendNode.bounds.right)
        assertTrue(ty in sendNode.bounds.top..sendNode.bounds.bottom)

        val sent = loadFixture("06_chat_sent_confirm.json")
        val sentSnap = UiTreeAnalyzer.buildCompactSnapshot(sent.windows)
        assertTrue(sentSnap.text.contains("On my way home"))
    }
}
