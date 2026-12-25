package com.jssdevops.weightsync.homey

import java.io.IOException
import java.net.InetAddress
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

interface HomeyApi {
    suspend fun scales(address: HomeyAddress, apiKey: String): HomeyResult<List<ScaleDevice>>
    suspend fun scale(address: HomeyAddress, apiKey: String, deviceId: String): HomeyResult<ScaleDevice>
}

/** Read-only client for the devices endpoint of a Homey Pro on the local network. */
class HomeyClient(
    private val http: OkHttpClient = defaultHttpClient(),
    private val baseUrl: (HomeyAddress) -> HttpUrl = HomeyAddress::baseUrl,
) : HomeyApi {

    /** All devices that hold at least one person's weight. */
    override suspend fun scales(address: HomeyAddress, apiKey: String): HomeyResult<List<ScaleDevice>> =
        get(devicesUrl(address).build(), apiKey) { json ->
            json.values.filterIsInstance<JsonObject>().mapNotNull(::parseScale).filter { it.people.isNotEmpty() }
        }

    override suspend fun scale(address: HomeyAddress, apiKey: String, deviceId: String): HomeyResult<ScaleDevice> =
        get(devicesUrl(address).addPathSegment(deviceId).build(), apiKey, ::parseScale)

    private fun devicesUrl(address: HomeyAddress) =
        baseUrl(address).newBuilder().addPathSegments("api/manager/devices/device")

    private suspend fun <T : Any> get(
        url: HttpUrl,
        apiKey: String,
        parse: (JsonObject) -> T?,
    ): HomeyResult<T> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(url).header("Authorization", "Bearer $apiKey").build()
            http.newCall(request).execute().use { response ->
                when (response.code) {
                    200 -> {
                        val body = Json.parseToJsonElement(response.body.string()) as? JsonObject
                        body?.let(parse)?.let { HomeyResult.Success(it) }
                            ?: HomeyResult.Unexpected("unreadable response")
                    }
                    401, 403 -> HomeyResult.KeyRejected
                    404 -> HomeyResult.NotFound
                    // Homey answers like this while it restarts.
                    502, 503, 504 -> HomeyResult.Unreachable
                    else -> HomeyResult.Unexpected("HTTP ${response.code}")
                }
            }
        } catch (_: IOException) {
            HomeyResult.Unreachable
        } catch (_: SerializationException) {
            HomeyResult.Unexpected("invalid JSON")
        } catch (_: IllegalArgumentException) {
            // OkHttp refuses header values with characters that no Homey key contains.
            HomeyResult.KeyRejected
        }
    }

    private fun parseScale(device: JsonObject): ScaleDevice? {
        val id = device.string("id") ?: return null
        val capabilities = device["capabilitiesObj"] as? JsonObject ?: JsonObject(emptyMap())
        return ScaleDevice(
            id = id,
            name = device.string("name") ?: "Scale",
            room = device.string("zoneName"),
            people = capabilities.mapNotNull { (capabilityId, value) ->
                (value as? JsonObject)?.let { parsePerson(capabilityId, it, capabilities) }
            },
        )
    }

    /** The scale also reports muscle mass and an unassigned weight; those are not used. */
    private fun parsePerson(capabilityId: String, capability: JsonObject, all: JsonObject): PersonWeight? {
        if (!capabilityId.startsWith(PERSON_PREFIX)) return null
        val suffix = capabilityId.removePrefix(PERSON_PREFIX)
        val title = capability.string("title")?.removePrefix("Weight ")?.trim()
        return PersonWeight(
            capabilityId = capabilityId,
            name = title?.ifEmpty { null } ?: suffix.replaceFirstChar(Char::uppercase),
            reading = Reading(
                kg = capability.number("value"),
                lastUpdated = parseInstant(capability["lastUpdated"]),
            ),
            fatMassKg = (all[FAT_MASS_PREFIX + suffix] as? JsonObject)?.number("value"),
        )
    }

    private fun parseInstant(element: JsonElement?): Instant? {
        val primitive = element as? JsonPrimitive ?: return null
        primitive.longOrNull?.let { return Instant.ofEpochMilli(it) }
        return try {
            primitive.contentOrNull?.let(Instant::parse)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

    companion object {
        private const val FAT_MASS_PREFIX = "measure_weight.fat_mass_"
        const val PERSON_PREFIX = "measure_weight.weight_"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .dns(HomeyLocalDns)
            .followRedirects(false)
            .connectTimeout(Duration.ofSeconds(5))
            .callTimeout(Duration.ofSeconds(20))
            .build()
    }
}

/**
 * Resolves `homeylocal.com` names without asking a DNS server. The name already contains the address, and many
 * routers block public names that point to private addresses.
 */
internal object HomeyLocalDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        HomeyAddress.ipFromHostname(hostname)?.let { listOf(InetAddress.getByName(it)) }
            ?: Dns.SYSTEM.lookup(hostname)
}
