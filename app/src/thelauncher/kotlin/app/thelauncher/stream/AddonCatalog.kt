package app.thelauncher.stream

import app.thelauncher.net.Http
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * "Browse addons" on the phone page: Stremio's public catalogue of community addons, as it is,
 * with who runs each one. The launcher adds none by itself.
 */
object AddonCatalog {
	private const val URL = "https://api.strem.io/addonscollection.json"

	suspend fun list(): JsonArray {
		val all = Http.json.parseToJsonElement(Http.get(URL, timeoutMs = 10_000)) as? JsonArray ?: return JsonArray(emptyList())
		return buildJsonArray {
			for (entry in all) {
				val address = (entry as? JsonObject)?.str("transportUrl")?.takeIf { it.startsWith("https://") && it.endsWith("/manifest.json") } ?: continue
				val manifest = entry["manifest"] as? JsonObject ?: continue
				val offers = (manifest["resources"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("name") ?: (it as? JsonPrimitive)?.contentOrNull }
				val streams = "stream" in offers
				if (!streams && "subtitles" !in offers) continue
				val hints = manifest["behaviorHints"] as? JsonObject
				if (hints?.str("adult") == "true") continue
				val needsSetup = hints?.str("configurationRequired") == "true"
				add(buildJsonObject {
					put("name", manifest.str("name") ?: continue)
					put("description", manifest.str("description").orEmpty().take(240))
					put("what", if (streams) "Streams" else "Subtitles")
					put("subtitles", !streams)
					put("host", runCatching { java.net.URI(address).host }.getOrNull().orEmpty())
					if (!needsSetup) put("url", address)
					if (needsSetup || hints?.str("configurable") == "true") put("setup", address.removeSuffix("/manifest.json") + "/configure")
				})
			}
		}
	}

	private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}
