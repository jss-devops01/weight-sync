package com.jssdevops.weightsync.homey

import java.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HomeyClientTest {
    private val server = MockWebServer()
    private val address = HomeyAddress.parse("192.168.1.10")!!
    private lateinit var client: HomeyClient

    @Before
    fun setUp() {
        server.start()
        client = HomeyClient(baseUrl = { server.url("/") })
    }

    @After
    fun tearDown() = server.close()

    private fun reply(code: Int, body: String = "") = server.enqueue(MockResponse(code = code, body = body))

    private fun scale() = runBlocking { client.scale(address, "secret", "scale-1") }

    @Test
    fun `reads people's weights and ignores the other values`() {
        reply(200, SCALE)
        val scale = (scale() as HomeyResult.Success).value
        assertEquals(
            listOf(
                PersonWeight(
                    "measure_weight.weight_anna", "Anna", Reading(57.4, Instant.parse("2026-03-10T07:12:00.123Z")), 12.1,
                ),
                PersonWeight("measure_weight.weight_ben", "Ben", Reading(null, null)),
            ),
            scale.people,
        )
        val request = server.takeRequest()
        assertEquals("/api/manager/devices/device/scale-1", request.target)
        assertEquals("Bearer secret", request.headers["Authorization"])
    }

    @Test
    fun `lists only devices with a weight per person`() {
        reply(200, """{"scale-1": $SCALE, "lamp-1": {"id": "lamp-1", "name": "Lamp", "capabilitiesObj": {"onoff": {"value": true}}}}""")
        val result = runBlocking { client.scales(address, "secret") } as HomeyResult.Success
        assertEquals(listOf("scale-1"), result.value.map { it.id })
    }

    @Test
    fun `accepts a timestamp in milliseconds`() {
        reply(200, SCALE.replace("\"2026-03-10T07:12:00.123Z\"", "1773126720123"))
        val person = (scale() as HomeyResult.Success).value.people.first()
        assertEquals(Instant.ofEpochMilli(1773126720123), person.reading.lastUpdated)
    }

    @Test
    fun `maps failures`() {
        for (code in listOf(401, 403)) {
            reply(code)
            assertEquals(HomeyResult.KeyRejected, scale())
        }
        reply(404)
        assertEquals(HomeyResult.NotFound, scale())
        reply(503)
        assertEquals(HomeyResult.Unreachable, scale())
        reply(500)
        assertTrue(scale() is HomeyResult.Unexpected)
        reply(200, "<html>")
        assertTrue(scale() is HomeyResult.Unexpected)
        server.close()
        assertEquals(HomeyResult.Unreachable, scale())
    }

    @Test
    fun `address becomes the certificate's hostname and resolves without DNS`() {
        assertEquals("https://192-168-1-10.homey.homeylocal.com/", address.baseUrl().toString())
        assertEquals("192.168.1.10", HomeyLocalDns.lookup(address.hostname).single().hostAddress)
        for (bad in listOf("", "homey.local", "192.168.1", "192.168.1.256", "192.168.1.10/x", "1.2.3.4.5")) {
            assertNull(bad, HomeyAddress.parse(bad))
        }
    }

    @Test
    fun `people rules filter, order and describe`() {
        val people = listOf("ben", "kid", "anna").map {
            PersonWeight("measure_weight.weight_$it", it, Reading(null, null))
        }
        val rules = PeopleRules.parse("anna:50-65, ben:75-")
        assertEquals(listOf("anna", "ben"), rules.filter(people).map { it.name })
        assertEquals("Readings from 50 to 65 kg", rules.describe("measure_weight.weight_anna"))
        assertEquals("Readings over 75 kg", rules.describe("measure_weight.weight_ben"))
        assertEquals(people, PeopleRules.parse("").filter(people))
        assertThrows(IllegalArgumentException::class.java) { PeopleRules.parse("anna 50-65") }
    }

    private companion object {
        const val SCALE = """
            {"id": "scale-1", "name": "Scale", "zone": "zone-1", "capabilitiesObj": {
              "measure_weight.weight_anna": {"title": "Weight Anna", "value": 57.4, "lastUpdated": "2026-03-10T07:12:00.123Z"},
              "measure_weight.weight_ben": {"title": "Weight Ben", "value": null, "lastUpdated": null},
              "measure_weight.fat_mass_anna": {"title": "Fat Mass Anna", "value": 12.1, "lastUpdated": "2026-03-10T07:12:30Z"},
              "measure_weight.scale_w": {"title": "Scale Weight", "value": 57.4, "lastUpdated": "2026-03-10T07:12:00Z"},
              "onoff.led": {"title": "LED", "value": false}
            }}
        """
    }
}
