package io.syncserve.app.util

import android.util.Log
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File

/**
 * Minimal reader for the engine's config.xml. We only need one thing from
 * it: the GUI API key generated on first start (`<gui><apikey>…</apikey>`).
 *
 * The wrapper never writes the engine config itself; `syncthing generate`
 * owns that file.
 */
object ConfigXml {

    private const val TAG = "ConfigXml"

    fun readApiKey(configFile: File): String? {
        if (!configFile.exists()) return null
        return try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(configFile.readText().reader())
            var event = parser.eventType
            var inGui = false
            var apiKey: String? = null
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when {
                        parser.name == "gui" -> inGui = true
                        inGui && parser.name == "apikey" -> apiKey = parser.nextText()
                    }
                    XmlPullParser.END_TAG -> if (parser.name == "gui") inGui = false
                }
                event = parser.next()
            }
            apiKey?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse ${configFile.absolutePath}", e)
            null
        }
    }
}
