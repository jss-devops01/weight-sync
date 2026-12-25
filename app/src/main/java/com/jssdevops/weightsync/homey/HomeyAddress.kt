package com.jssdevops.weightsync.homey

import okhttp3.HttpUrl

/**
 * Homey's IP address on the home network.
 *
 * Homey serves a valid certificate for `<ip-with-dashes>.homey.homeylocal.com`. Using that name keeps the
 * API key encrypted, and proves the other side is a Homey when the phone is on somebody else's Wi-Fi.
 */
@JvmInline
value class HomeyAddress private constructor(val ip: String) {

    val hostname: String get() = ip.replace('.', '-') + HOST_SUFFIX

    fun baseUrl(): HttpUrl = HttpUrl.Builder().scheme("https").host(hostname).build()

    companion object {
        private const val HOST_SUFFIX = ".homey.homeylocal.com"

        /** Returns null unless [input] is a dotted IPv4 address. */
        fun parse(input: String): HomeyAddress? {
            val octets = input.trim().split('.')
            val valid = octets.size == 4 && octets.all { part ->
                part.length in 1..3 && part.all { it in '0'..'9' } && part.toInt() <= 255
            }
            return if (valid) HomeyAddress(octets.joinToString(".") { it.toInt().toString() }) else null
        }

        /** Turns a `homeylocal.com` name back into its IP address, or returns null for any other host. */
        fun ipFromHostname(hostname: String): String? =
            if (hostname.endsWith(HOST_SUFFIX)) {
                parse(hostname.removeSuffix(HOST_SUFFIX).replace('-', '.'))?.ip
            } else {
                null
            }
    }
}
