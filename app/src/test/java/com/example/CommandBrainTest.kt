package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandBrainTest {

    @Test
    fun `parses hindi and hinglish flashlight commands`() {
        val onPlan = CommandBrain.parseOffline("Torch on karo", "hi-IN")
        assertEquals("DEVICE_SETTING", onPlan.actions.first().type)
        assertEquals("FLASHLIGHT_ON", onPlan.actions.first().value)

        val offPlan = CommandBrain.parseOffline("टॉर्च बंद करो", "hi-IN")
        assertEquals("DEVICE_SETTING", offPlan.actions.first().type)
        assertEquals("FLASHLIGHT_OFF", offPlan.actions.first().value)
    }

    @Test
    fun `parses volume silent and brightness commands`() {
        val silent = CommandBrain.parseOffline("Phone silent karo", "hi-IN")
        assertEquals("VOLUME_SILENT", silent.actions.first().value)

        val maxVol = CommandBrain.parseOffline("Sound full karo", "hi-IN")
        assertEquals("VOLUME_MAX", maxVol.actions.first().value)

        val brightDown = CommandBrain.parseOffline("Brightness kam karo", "hi-IN")
        assertEquals("BRIGHTNESS_DOWN", brightDown.actions.first().value)
    }

    @Test
    fun `parses alarm and timer commands`() {
        val alarm = CommandBrain.parseOffline("Subah 6 baje ka alarm lagao", "hi-IN")
        assertEquals("ALARM", alarm.actions.first().value)
        assertEquals("6:00", alarm.actions.first().extra)

        val timer = CommandBrain.parseOffline("5 minute ka timer lagao", "hi-IN")
        assertEquals("TIMER", timer.actions.first().value)
        assertEquals("300", timer.actions.first().extra)
    }

    @Test
    fun `parses youtube and google deep link searches`() {
        val yt = CommandBrain.parseOffline("YouTube par Lo-Fi music search karo", "hi-IN")
        assertEquals("OPEN_URL", yt.actions.first().type)
        assertTrue(yt.actions.first().value.startsWith("https://www.youtube.com/results?search_query="))

        val google = CommandBrain.parseOffline("Google par weather search karo", "hi-IN")
        assertEquals("OPEN_URL", google.actions.first().type)
        assertTrue(google.actions.first().value.startsWith("https://www.google.com/search?q="))
    }

    @Test
    fun `parses calls answer call and ui automation`() {
        val call = CommandBrain.parseOffline("Rahul ko call karo", "hi-IN")
        assertEquals("CALL_CONTACT", call.actions.first().type)
        assertEquals("Rahul", call.actions.first().value)

        val answer = CommandBrain.parseOffline("Call uthao", "hi-IN")
        assertEquals("ANSWER_CALL", answer.actions.first().type)

        val click = CommandBrain.parseOffline("Send par click karo", "hi-IN")
        assertEquals("CLICK_TEXT", click.actions.first().type)
        assertEquals("Send", click.actions.first().value)

        val type = CommandBrain.parseOffline("Hello Alexa type karo", "hi-IN")
        assertEquals("TYPE_TEXT", type.actions.first().type)
        assertEquals("Hello Alexa", type.actions.first().value)
    }

    @Test
    fun `parses android settings and system quick actions`() {
        val wifi = CommandBrain.parseOffline("Wi-Fi on karo", "hi-IN")
        assertEquals("WIFI", wifi.actions.first().value)
        assertEquals("ON", wifi.actions.first().extra)

        val screenshot = CommandBrain.parseOffline("Screenshot lo", "hi-IN")
        assertEquals("SCREENSHOT", screenshot.actions.first().type)

        val openApp = CommandBrain.parseOffline("Instagram kholo", "hi-IN")
        assertEquals("OPEN_APP", openApp.actions.first().type)
        assertEquals("Instagram", openApp.actions.first().value)
    }

    @Test
    fun `knows own name Alexa and parses wake word prefixed commands`() {
        val identityHi = CommandBrain.parseOffline("तुम्हारा नाम क्या है", "hi-IN")
        assertTrue(identityHi.speak.contains("एलेक्सा"))

        val identityEn = CommandBrain.parseOffline("What is your name?", "en-IN")
        assertTrue(identityEn.speak.contains("Alexa"))

        val wakeOnly = CommandBrain.extractWakeWordCommand("एलेक्सा")
        assertTrue(wakeOnly.first)
        assertEquals("", wakeOnly.second)

        val wakeWithCmd = CommandBrain.extractWakeWordCommand("Hey Alexa torch on karo")
        assertTrue(wakeWithCmd.first)
        assertEquals("torch on karo", wakeWithCmd.second)

        val directWakeCmd = CommandBrain.parseOffline("एलेक्सा टॉर्च चालू करो", "hi-IN")
        assertEquals("FLASHLIGHT_ON", directWakeCmd.actions.first().value)
    }

    @Test
    fun `parses clear history default assistant and voice tuning commands`() {
        val clearHi = CommandBrain.parseOffline("पुरानी हिस्ट्री डिलीट करो", "hi-IN")
        assertEquals("CLEAR_HISTORY", clearHi.actions.first().type)

        val clearEn = CommandBrain.parseOffline("Clear all history", "en-IN")
        assertEquals("CLEAR_HISTORY", clearEn.actions.first().type)

        val defaultAssist = CommandBrain.parseOffline("डिफ़ॉल्ट वॉइस असिस्टेंट सेटिंग खोलो", "hi-IN")
        assertEquals("DEVICE_SETTING", defaultAssist.actions.first().type)
        assertEquals("DEFAULT_ASSISTANT", defaultAssist.actions.first().value)

        val repeat = CommandBrain.parseOffline("दोबारा बोलो", "hi-IN")
        assertEquals("REPEAT_LAST", repeat.actions.first().type)

        val stop = CommandBrain.parseOffline("चुप हो जाओ", "hi-IN")
        assertEquals("STOP_SPEAKING", stop.actions.first().type)

        val slow = CommandBrain.parseOffline("धीरे बोलो", "hi-IN")
        assertEquals("VOICE_CONTROL", slow.actions.first().type)
        assertEquals("SLOWER", slow.actions.first().value)

        val nextVoice = CommandBrain.parseOffline("आवाज़ बदलो", "hi-IN")
        assertEquals("VOICE_CONTROL", nextVoice.actions.first().type)
        assertEquals("NEXT_VOICE", nextVoice.actions.first().value)
    }
}
