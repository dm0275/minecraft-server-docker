import com.fussionlabs.ForgeVersionUpdater
import com.fussionlabs.Utils
import com.fussionlabs.data.*
import com.fussionlabs.forgeReport
import java.io.ByteArrayOutputStream

val dockerBuilder = "docker-builder"
val qname = "dm0275/minecraft-server"
val latestTag = "${qname}:latest"
val worldName = System.getenv("WORLD") ?: "world"
val loadImages = System.getenv("LOAD_IMAGES") ?: "false"

// Vanilla Config
val vanillaVersions = Utils.readConfig(File("$projectDir/config/vanilla-versions.yaml"))
val vanillaDirectories = listOf("data/$worldName/world", "data/$worldName/mods")

// Forge Config
val forgeDirectories = listOf("data_forge/$worldName/world", "data_forge/$worldName/mods")
val forgeConfigFile = file("config/forge-versions.yaml")
val forgeVersions = Utils.readConfig(forgeConfigFile)

// Fabric Config
val fabricDirectories = listOf("data_fabric/$worldName/world", "data_fabric/$worldName/mods")
val fabricVersions = Utils.readConfig(File("$projectDir/config/fabric-versions.yaml"))

tasks.register("test") {
    doLast {
        println(vanillaVersions)
    }
}

fun registerForgeCheck(
    taskName: String,
    heading: String,
    check: ForgeVersionUpdater.(File) -> List<ForgeVersionUpdater.Check>
) {
    tasks.register(taskName) {
        group = "Minecraft"
        description = heading
        doLast {
            val report = forgeReport(heading, ForgeVersionUpdater().check(forgeConfigFile))
            logger.lifecycle(report)
            val reportFile = layout.buildDirectory.file("forge-report.md").get().asFile
            reportFile.parentFile.mkdirs()
            reportFile.writeText(report)
        }
    }
}

registerForgeCheck("updateForgeVersions", "Update pinned Forge builds", ForgeVersionUpdater::update)
registerForgeCheck("discoverForgeVersions", "Discover new Minecraft releases with Forge support", ForgeVersionUpdater::discover)

tasks.register("dockerLogin", Exec::class.java) {
    commandLine("bash", "-c", "printenv DOCKER_TOKEN | docker login -u ${'$'}DOCKER_USERNAME --password-stdin")
}

tasks.register("setupDockerBuilder") {
    doLast {
        val stdout = ByteArrayOutputStream()
        exec {
            commandLine = listOf("docker", "buildx", "ls")
            standardOutput = stdout
            errorOutput = stdout
            isIgnoreExitValue = true
        }

        if (!stdout.toString().contains(dockerBuilder)) {
            exec {
                commandLine = listOf("docker", "buildx", "create", "--name", dockerBuilder, "--driver", "docker-container")
            }
        }
    }
}

vanillaVersions.forEachIndexed { index, serverConfig ->
    var buildCmd = "docker buildx build --builder $dockerBuilder " +
                        "--platform=linux/amd64,linux/arm64 " +
                        "--file vanilla/Dockerfile " +
                        "--build-arg mc_version=${serverConfig.version} " +
                        "--build-arg mc_url_link=${serverConfig.url} " +
                        "--build-arg java_version=${serverConfig.javaVersion} " +
                        "-t ${qname}:${serverConfig.version}"

    tasks.register("buildVanilla${serverConfig.version}", Exec::class.java) {
        group = "Minecraft"
        description = "Build Minecraft server v${serverConfig.version} image"
        dependsOn("setupDockerBuilder")

        if (serverConfig.latest) {
            buildCmd += " -t $latestTag"
        }
        commandLine = "$buildCmd .".split(" ")
    }

    tasks.register("pushVanilla${serverConfig.version}", Exec::class.java) {
        group = "Minecraft"
        description = "Push Minecraft server v${serverConfig.version} image"
        dependsOn("dockerLogin")
        dependsOn("setupDockerBuilder")

        if (serverConfig.latest) {
            buildCmd += " -t $latestTag"
        }
        commandLine = "$buildCmd --push .".split(" ")
    }
}

forgeVersions.forEach { serverConfig ->
    val forgeTag = "${qname}:forge-${serverConfig.version}"
    val latestTagArg = if (serverConfig.latest) " -t $latestTag" else ""
    val buildCmd = "docker buildx build --builder $dockerBuilder " +
            "--platform=linux/amd64,linux/arm64 " +
            "--file forge/Dockerfile " +
            "--build-arg mc_version=${serverConfig.version} " +
            "--build-arg forge_version=${serverConfig.forgeVersion} " +
            "--build-arg java_version=${serverConfig.javaVersion} " +
            "-t $forgeTag -t $forgeTag-${serverConfig.forgeVersion}$latestTagArg"

    tasks.register("buildForge${serverConfig.version}", Exec::class.java) {
        group = "Minecraft"
        description = "Build Minecraft Forge server v${serverConfig.version} image (forge v${serverConfig.forgeVersion})"
        dependsOn("setupDockerBuilder")

        val loadArg = if (loadImages == "true") " --load" else ""
        commandLine = "$buildCmd$loadArg .".split(" ")
    }

    tasks.register("pushForge${serverConfig.version}", Exec::class.java) {
        group = "Minecraft"
        description = "Push Minecraft Forge server v${serverConfig.version} image"
        dependsOn("dockerLogin")
        dependsOn("setupDockerBuilder")

        commandLine = "$buildCmd --push .".split(" ")
    }
}

fabricVersions.forEach { serverConfig ->
    val fabricTag = "${qname}:fabric-${serverConfig.version}"
    val latestTagArg = if (serverConfig.latest) " -t $latestTag" else ""
    val buildCmd = "docker buildx build --builder $dockerBuilder " +
            "--platform=linux/amd64,linux/arm64 " +
            "--file fabric/Dockerfile " +
            "--build-arg mc_version=${serverConfig.version} " +
            "--build-arg fabric_version=${serverConfig.fabricVersion} " +
            "--build-arg fabric_installer_version=${serverConfig.fabricInstallerVersion} " +
            "--build-arg java_version=${serverConfig.javaVersion} " +
            "-t $fabricTag -t $fabricTag-${serverConfig.fabricVersion}$latestTagArg"

    tasks.register("buildFabric${serverConfig.version}", Exec::class.java) {
        group = "Minecraft"
        description = "Build Minecraft Fabric server v${serverConfig.version} image (fabric v${serverConfig.fabricVersion})"
        dependsOn("setupDockerBuilder")

        commandLine = "$buildCmd .".split(" ")
    }

    tasks.register("pushFabric${serverConfig.version}", Exec::class.java) {
        group = "Minecraft"
        description = "Push Minecraft Fabric server v${serverConfig.version} image"
        dependsOn("dockerLogin")
        dependsOn("setupDockerBuilder")

        commandLine = "$buildCmd --push .".split(" ")
    }
}

tasks.register("setupBuild") {
    val config = TaskMatrix()
    val taskList = tasks.matching { task -> task.name.startsWith("build") && !task.name.contains("buildEnvironment") }
    taskList.forEach { task ->
        config.include.add(Include(task.name))
    }
    val data = Utils.convertToJson(config)
    val buildJson = File("$projectDir/output.json")
    buildJson.writeText(data)
}

tasks.register("setupPush") {
    val config = TaskMatrix()
    val taskList = tasks.matching { task -> task.name.startsWith("push") }
    taskList.forEach { task ->
        config.include.add(Include(task.name))
    }
    val data = Utils.convertToJson(config)
    val buildJson = File("$projectDir/output.json")
    buildJson.writeText(data)
}
