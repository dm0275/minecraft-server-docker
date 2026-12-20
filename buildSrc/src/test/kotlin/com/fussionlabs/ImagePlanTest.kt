package com.fussionlabs

import com.fussionlabs.data.ServerConfig
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ImagePlanTest {
    private val forge = ServerConfig("17", "1.20.1", forgeVersion = "47.4.28")
    private val fabric = ServerConfig("17", "1.20.1", fabricVersion = "0.16.9", fabricInstallerVersion = "1.0.1")
    private val vanilla = ServerConfig("21", "1.21.1", url = "https://example.org/server.jar")
    private val images = mapOf(
        "forge" to listOf(forge, ServerConfig("25", "26.1", forgeVersion = "62.0.9")),
        "fabric" to listOf(fabric),
        "vanilla" to listOf(vanilla)
    )
    private val tasks = listOf("Forge1.20.1", "Forge26.1", "Fabric1.20.1", "Vanilla1.21.1")

    private fun plan(
        previous: Map<String, List<ServerConfig>> = images,
        paths: Set<String> = emptySet(),
        requested: String = "changed",
        prefix: String = "build"
    ) = ImagePlan.select(tasks.map { prefix + it }, images, previous, paths, requested).map { it.task }.toSet()

    @Test fun ignoresNonImageChangesAndConfigurationOrder() {
        val previous = images + ("forge" to images.getValue("forge").reversed())
        assertTrue(plan(previous, setOf("README.md", ".github/workflows/main.yml", "config/forge-versions.yaml")).isEmpty())
    }

    @Test fun sameMinecraftVersionAcrossLoadersIsIndependent() {
        val previous = images + ("forge" to listOf(forge.copy(forgeVersion = "47.4.27"), images.getValue("forge")[1]))
        assertEquals(setOf("buildForge1.20.1"), plan(previous))
        assertEquals(setOf("pushForge1.20.1"), plan(previous, prefix = "push"))
    }

    @Test fun addsNewImagesWithoutRebuildingRemovedOnes() {
        val previous = images + ("forge" to listOf(forge, forge.copy(version = "1.19.2")))
        assertEquals(setOf("buildForge26.1"), plan(previous))
        val removed = images + ("forge" to images.getValue("forge") + forge.copy(version = "1.19.2"))
        assertTrue(plan(removed).isEmpty())
    }

    @Test fun comparesLoaderInstallerJavaUrlAndTagSettings() {
        for (old in listOf(fabric.copy(fabricVersion = "0.15.0"), fabric.copy(fabricInstallerVersion = "1.0.0"),
                           fabric.copy(javaVersion = "21"), fabric.copy(latest = true))) {
            assertEquals(setOf("buildFabric1.20.1"), plan(images + ("fabric" to listOf(old))))
        }
        assertEquals(setOf("buildVanilla1.21.1"), plan(images + ("vanilla" to listOf(vanilla.copy(url = "old")))))
    }

    @Test fun combinesDockerfileAndPerVersionChanges() {
        val previous = images + ("vanilla" to listOf(vanilla.copy(javaVersion = "17")))
        assertEquals(setOf("buildForge1.20.1", "buildForge26.1", "buildVanilla1.21.1"),
            plan(previous, setOf("forge/Dockerfile", "config/vanilla-versions.yaml")))
    }

    @Test fun sharedFilesAndFullRefreshSelectEverything() {
        for (path in listOf("files/entrypoint.sh", "files/start-minecraft.sh", "files/server.properties.bk",
                            "build.gradle.kts", ".dockerignore", "gradle/wrapper/gradle-wrapper.properties")) {
            assertEquals(path, tasks.size, plan(paths = setOf(path)).size)
        }
        assertEquals(tasks.size, plan(requested = "all").size)
    }

    @Test fun manualSelectionRequiresExactKnownIds() {
        assertEquals(setOf("pushForge26.1", "pushFabric1.20.1"),
            plan(requested = "forge-26.1, fabric-1.20.1", prefix = "push"))
        assertThrows(IllegalArgumentException::class.java) { plan(requested = "forge-26.1,missing") }
        assertThrows(IllegalArgumentException::class.java) { plan(requested = "") }
    }

    @Test fun partialPublishRetriesOnlyOutstandingInputsAndScheduledRefreshes() {
        val directory = Files.createTempDirectory("publish-plan").toFile()
        try {
            val pushes = tasks.map { "push$it" }
            for (sha in listOf("old", "new")) {
                val snapshot = directory.resolve(sha)
                snapshot.resolve("config").mkdirs()
                snapshot.resolve("paths").writeText(if (sha == "old") "files/entrypoint.sh\u0000" else "")
                for ((family, servers) in images) {
                    Utils.mapper.writeValue(snapshot.resolve("config/$family-versions.yaml"), mapOf("serverList" to servers))
                }
            }
            fun selected() = ImagePlan.selectPublished(pushes, images, directory).map { it.task }
            val baselines = directory.resolve("baselines.json")
            baselines.writeText(Utils.gson.toJson(pushes.associateWith { if (it == pushes.first()) "old" else "new" }))
            assertEquals(listOf(pushes.first()), selected())

            baselines.writeText(Utils.gson.toJson(pushes.drop(1).associateWith { "new" }))
            assertEquals(listOf(pushes.first()), selected())
            baselines.writeText(Utils.gson.toJson(pushes.associateWith { "new" }))
            assertTrue(selected().isEmpty())
            directory.resolve("refresh.json").writeText(Utils.gson.toJson(mapOf(pushes.last() to "Base digest changed")))
            assertEquals(listOf(pushes.last()), selected())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun malformedInputCannotBeSilentlySkipped() {
        assertThrows(IllegalArgumentException::class.java) {
            ImagePlan.select(emptyList(), images, images, emptySet(), "changed")
        }
    }
}
