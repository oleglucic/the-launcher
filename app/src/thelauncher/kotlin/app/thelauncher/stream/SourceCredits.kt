package app.thelauncher.stream

import app.thelauncher.config.LauncherConfig
import app.thelauncher.net.Http
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Who runs the sources the user added, in their own words. Only the name and the website go to the
 * page: the full address can hold the user's keys.
 */
object SourceCredits {
	suspend fun list(config: LauncherConfig): JsonArray = coroutineScope {
		val found = (config.streamAddons + config.subtitleAddons).distinct().map { address -> async { address to runCatching { name(address) } } }.awaitAll()
		buildJsonArray {
			for ((address, name) in found) {
				val host = runCatching { java.net.URI(address.substringBefore('?')).host }.getOrNull() ?: continue
				add(buildJsonObject {
					put("name", name.getOrNull() ?: host)
					put("host", host)
					put("answers", name.isSuccess)
				})
			}
			// Not a source: it only tells what's inside the files the sources name.
			if (config.streamAddons.isNotEmpty() && config.raw("file_facts") != "off") add(buildJsonObject {
				put("name", "RemuxDB")
				put("host", RemuxDb.HOST)
				put("answers", true)
			})
		}
	}

	private suspend fun name(address: String): String? =
		if (Torznab.isAddress(address)) Torznab.serverName(Http.get(Torznab.capabilities(address), timeoutMs = 6_000))
		else ((Http.json.parseToJsonElement(Http.get(address, timeoutMs = 6_000)) as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull?.trim()?.take(80)?.ifEmpty { null }
}
