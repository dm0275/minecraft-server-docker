package com.fussionlabs

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ForgeVersionUpdaterTest {
    @get:Rule val folder = TemporaryFolder()

    private val original = """
        serverList:
          - version: 1.21.4
            javaVersion: 21
            latest: true
            forgeVersion: 54.1.20
    """.trimIndent() + "\n"

    private fun config() = folder.newFile().apply { writeText(original) }

    private val promotions = """
        {"promos":{
          "1.21.3-latest":"53.1.16", "1.21.4-latest":"54.1.22",
          "1.21.5-recommended":"55.1.18", "1.21.9-latest":"59.0.5",
          "1.21.10-latest":"60.1.18", "26.1-latest":"62.0.9", "26.2-latest":"65.1.8"
        }}
    """.trimIndent()

    private fun release(id: String, day: Int, type: String = "release") = """
        {"id":"$id","type":"$type","releaseTime":"2026-01-0${day}T12:00:00+00:00",
         "url":"https://piston-meta.mojang.com/v1/packages/test/$id.json"}
    """.trimIndent()

    private val manifest = """
        {"versions":[
          ${release("26.2", 7, "snapshot")}, ${release("26.1", 6)},
          ${release("1.21.10", 5)}, ${release("1.21.9", 4)}, ${release("1.21.5", 3)},
          ${release("1.21.4", 2)}, ${release("1.21.3", 1)}
        ]}
    """.trimIndent()

    private fun updater(feed: String = promotions) = ForgeVersionUpdater { url ->
        val id = url.substringAfterLast('/').removeSuffix(".json")
        val json = when (id) {
            "promotions_slim" -> feed
            "version_manifest_v2" -> manifest
            "1.21.9", "1.21.10", "26.1" -> """
                {"id":"$id","downloads":{"server":{}},"javaVersion":{"majorVersion":${if (id == "26.1") 25 else 21}}}
            """
            else -> error("Unexpected request for $url")
        }
        JsonParser.parseString(json).asJsonObject
    }

    @Test fun updateOnlyChangesExistingPinsAndReportsUnchangedBuilds() {
        val file = config()
        val updater = updater()
        val row = updater.update(file).single()
        assertEquals("54.1.20", row.current)
        assertEquals("54.1.22", row.latest)
        assertEquals("Update available", row.status)
        val expected = original.replace("54.1.20", "54.1.22")
        assertEquals(expected, file.readText())
        assertEquals("Up to date", updater.update(file).single().status)
        assertEquals(expected, file.readText())
    }

    @Test fun discoveryOnlyAppendsNewerStableReleasesWithLatestBuilds() {
        val file = config()
        val updater = updater()
        val rows = updater.discover(file)
        assertEquals(listOf("1.21.9", "1.21.10", "26.1"), rows.map { it.minecraft })
        assertEquals(listOf(21, 21, 25), rows.map { it.newJava })
        val result = file.readText()
        assertTrue(result.startsWith(original))
        val servers = Utils.readConfig(file)
        assertEquals(listOf("1.21.4"), servers.filter { it.latest }.map { it.version })
        assertEquals(listOf("54.1.20", "59.0.5", "60.1.18", "62.0.9"), servers.map { it.forgeVersion })
        assertEquals("26.1", servers.last().version)
        assertEquals("25", servers.last().javaVersion)
        assertTrue(updater.discover(file).isEmpty())
        assertEquals(result, file.readText())
    }

    @Test fun invalidBuildDoesNotLeavePartialAdditions() {
        val file = config()
        assertThrows(IllegalStateException::class.java) {
            updater(promotions.replace("62.0.9", "bad build")).discover(file)
        }
        assertEquals(original, file.readText())
    }

    @Test fun missingForgeMetadataDoesNotRewritePins() {
        val file = config()
        assertThrows(IllegalStateException::class.java) { updater("""{"promos":{}}""").update(file) }
        assertEquals(original, file.readText())
    }

    @Test fun summaryShowsBothVersionsAndTheOutcome() {
        val file = config()
        val updater = updater()
        val updates = forgeReport("Updates", updater.update(file))
        assertTrue(updates.contains("| 1.21.4 | 54.1.20 | 54.1.22 | Update available |"))
        val additions = forgeReport("New releases", updater.discover(file))
        assertTrue(additions.contains("| 26.1 | — | 62.0.9 | New (Java 25) |"))
        assertTrue(forgeReport("New releases", updater.discover(file)).contains("No new Minecraft releases"))
    }
}
