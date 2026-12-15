# Minecraft Server

## Overview
This project creates Docker images for running Minecraft servers, supporting both Vanilla and Forge versions.

## Requirements
* Docker
* Docker-compose

## Configurable Settings (via environment variables)
| Setting                       | Default Value           | Notes                                                  |
|-------------------------------|-------------------------|--------------------------------------------------------|
| JAVA_MIN_MEM                  | 1G                      |                                                        |
| JAVA_MAX_MEM                  | 2G                      |                                                        |
| GAMEMODE                      | 0                       | See notes on acceptable values                         |
| MAXPLAYERS                    | 20                      |                                                        |
| DIFFICULTY                    | 1                       | See notes on acceptable values                         |
| MOTD                          | Docker Minecraft Server | Message to be displayed in the server list of players. |
| ENABLE_CMD_BLOCK              | null                    |                                                        |
| MAX_TICK_TIME                 | 60000                   |                                                        |
| GENERATOR_SETTINGS            | null                    |                                                        |
| ALLOW_NETHER                  | true                    |                                                        |
| FORCE_GAMEMODE                | false                   |                                                        |
| ENABLE_QUERY                  | false                   |                                                        |
| PLAYER_IDLE_TIMEOUT           | 0                       |                                                        |
| SPAWN_MONSTERS                | true                    |                                                        |
| OP_PERMISSION_LEVEL           | 4                       |                                                        |
| PVP                           | true                    |                                                        |
| SNOOPER_ENABLED               | true                    |                                                        |
| LEVEL_TYPE                    | DEFAULT                 |                                                        |
| HARDCORE                      | false                   |                                                        |
| NETWORK_COMPRESSION_THRESHOLD | 256                     |                                                        |
| RESOURCE_PACK_SHA1            | null                    |                                                        |
| MAX_WORLD_SIZE                | 29999984                |                                                        |
| SERVER_PORT                   | 25565                   |                                                        |
| SERVER_IP                     | null                    |                                                        |
| SPAWN_NPCS                    | true                    |                                                        |
| ALLOW_FLIGHT                  | false                   |                                                        |
| LEVEL_NAME                    | world                   |                                                        |
| VIEW_DISTANCE                 | 10                      |                                                        |
| RESOURCE_PACK                 | null                    |                                                        |
| SPAWN_ANIMALS                 | true                    |                                                        |
| WHITE_LIST                    | false                   |                                                        |
| GENERATE_STRUCTURES           | true                    |                                                        |
| ONLINE_MODE                   | true                    |                                                        |
| MAX_BUILD_HEIGHT              | 256                     |                                                        |
| LEVEL_SEED                    | null                    |                                                        |
| PREVENT_PROXY_CONNECTIONS     | false                   |                                                        |
| USE_NATIVE_TRANSPORT          | true                    |                                                        |
| ENABLE_RCON                   | false                   |                                                        |
| RCON_PORT                     | 25575                   | Publish this port (e.g., `-p 25575:25575`) when RCON is enabled. |
| RCON_PASSWORD                 | minecraft               | Required for RCON connections when `ENABLE_RCON=true`.  |


_Gamemode: Survival mode is gametype=0, Creative is gametype=1, Adventure is gametype=2, and Spectator is gametype=3_

_Difficulty: Defines the difficulty (such as damage dealt by mobs and the way hunger and poison affects players) of the server. Possible values are 0 (Peaceful)-3(Hard)_

## Usage
The recommended method to start Minecraft servers is by using the `mcrun` CLI tool, which can be downloaded from [here](https://github.com/dm0275/mcrun).

To start a Forge server, use the following command:

```bash
mcrun forge start --world-name <world_name>
```

Additional flags are also available to customize the server configuration:

```bash
Usage:
  mcrun forge start [flags]

Flags:
      --enable-cmd-block    Enable Command Block (default: true)
      --gamemode string     Set Gamemode: 0 for Survival, 1 for Creative, 2 for Adventure, and 3 for Spectator (default: "0")
  -h, --help                Display help for the start command
      --max-memory string   Set maximum memory limit (default: "3G")
      --min-memory string   Set minimum memory limit (default: "3G")
      --port string         Specify server port (default: "25565")
      --seed string         Set Minecraft world seed
      --version string      Specify Minecraft version (default: "forge-1.20.1")
      --world-name string   Set a name for the Minecraft server
```

Alternatively, you can run the server directly using Docker:

```bash
docker run --rm -d -e JAVA_MIN_MEM=3G -e JAVA_MAX_MEM=3G \
    -e GAMEMODE=1 -e MAX_PLAYERS=10 \
    -v $WORLD_DIR:/opt/minecraft/world -v $MODS_DIR:/opt/minecraft/mods -p 25565:25565 \
    dm0275/minecraft-server:latest
```

To enable RCON, add `-e ENABLE_RCON=true -e RCON_PASSWORD=<secret> [-e RCON_PORT=25575]` and publish the RCON port (default `-p 25575:25575`).

Forge and Fabric images are published with a Minecraft-version tag and a tag that also includes the loader version.

| Loader | Tag format | Example |
| --- | --- | --- |
| Forge | `forge-<minecraft-version>-<forge-version>` | `dm0275/minecraft-server:forge-1.20.1-47.4.29` |
| Fabric | `fabric-<minecraft-version>-<fabric-loader-version>` | `dm0275/minecraft-server:fabric-1.20.1-0.16.9` |

## Building from Source
The following tasks are available for building Minecraft server images:

```plaintext
Minecraft tasks
---------------
buildForge1.12.2 - Build Minecraft Forge server v1.12.2 image
buildForge1.13.2 - Build Minecraft Forge server v1.13.2 image
buildForge1.14.4 - Build Minecraft Forge server v1.14.4 image
buildForge1.15.2 - Build Minecraft Forge server v1.15.2 image
buildForge1.16.5 - Build Minecraft Forge server v1.16.5 image
buildForge1.18.2 - Build Minecraft Forge server v1.18.2 image
buildForge1.19.2 - Build Minecraft Forge server v1.19.2 image
buildForge1.19.3 - Build Minecraft Forge server v1.19.3 image
buildForge1.20.1 - Build Minecraft Forge server v1.20.1 image
buildForge1.20.4 - Build Minecraft Forge server v1.20.4 image
buildVanilla1.13.2 - Build Minecraft server v1.13.2 image
buildVanilla1.14.4 - Build Minecraft server v1.14.4 image
buildVanilla1.15.2 - Build Minecraft server v1.15.2 image
buildVanilla1.16.5 - Build Minecraft server v1.16.5 image
buildVanilla1.17.1 - Build Minecraft server v1.17.1 image
buildVanilla1.18.1 - Build Minecraft server v1.18.1 image
buildVanilla1.19.2 - Build Minecraft server v1.19.2 image
buildVanilla1.19.3 - Build Minecraft server v1.19.3 image
```

### Selecting Docker images in GitHub Actions

CI compares the PR test merge with its base commit. The Publish workflow compares `master` with the last successful push or scheduled Publish run. A failed run or targeted manual publish does not advance that baseline. When the base commit is unavailable, the planner selects every image.

| Input that changed | Images selected |
| --- | --- |
| A version entry in `config/*-versions.yaml` | The added or modified Minecraft version for that loader |
| A loader directory such as `forge/` | Every version of that loader |
| Shared files under `files/`, Docker ignore rules, or shared Gradle build definitions | All images |
| Documentation, workflow metadata, YAML comments or entry order | None |

The job summary lists selections and reasons. Removing an entry leaves existing registry tags intact. When the plan is empty, CI still requires successful setup and an intentional matrix skip. Publish skips the production approval and image jobs.

Regular builds can reuse BuildKit layers from each image's version tag. Published images include inline cache metadata. **Every Sunday at 3:17 AM Chicago time**, Publish requests a full refresh with `--pull --no-cache` to pick up upstream changes.

To force a fresh build, run **Actions → Publish → Run workflow** on `master`. Set `images` to `all` or use comma-separated IDs such as `forge-1.18.2,vanilla-1.21.1,fabric-1.20.1`. Local `setupBuild` and `setupPush` tasks still generate the full matrix by default.

### Publish approvals

The [publish policy](.github/scripts/publish_policy.py) checks GitHub account IDs and merged PR records. Commit author and committer names cannot authorize a release.

- Routine version updates can publish automatically when `@dm0275` triggers the push and merged every pending PR. This includes PRs opened by bots or contributors. Owner-initiated manual runs also qualify.
- Scheduled runs, other accounts, and changes outside the three version files, `README.md`, `.gitignore` and `docker-compose.yml` require approval. This includes workflow, Gradle, Dockerfile and script changes.
- The policy looks back to the latest successful run that actually published an image, including a manual publish. Empty runs cannot clear a pending review. If the policy cannot verify the history within ten successful runs or ten pending merges, it requests review.

For a review, check the policy summary and pending changes, then approve `docker-publish-review` once for the run. The workflow verifies the approval before starting the image jobs.

Both environments must be restricted to the `master` branch. Keep `docker-publish-review` secret-free with `@dm0275` as required reviewer and administrator bypass disabled. Only `docker-production` holds the Docker credentials. Removing its blanket reviewer after this workflow is on `master` enables automatic publishing. Any workflow on `master` can then request those credentials, so review changes to workflows and build code before merging.

### Update Forge Versions

Run the update task from the repository root with Java 17.

```bash
./gradlew updateForgeVersions
```

The task checks each Minecraft version in [config/forge-versions.yaml](config/forge-versions.yaml) against the [Forge promotions feed](https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json) and updates its `forgeVersion` pin.

The [Update Forge versions workflow](.github/workflows/update-forge.yml) runs every Friday at 9 AM Chicago time. You can also start it manually from GitHub Actions. Two jobs start from `master` and maintain separate draft PRs.

| Gradle task | Proposed changes |
| --- | --- |
| `updateForgeVersions` | Update Forge builds for existing Minecraft versions. |
| `discoverForgeVersions` | Add stable Minecraft releases newer than the newest configured release that have a Forge `latest` build. |

Discovery uses [Mojang's release manifest](https://piston-meta.mojang.com/mc/game/version_manifest_v2.json) and each release's server and Java metadata. It leaves older gaps, existing pins, and the Docker `latest` tag unchanged.

Each job posts a summary and skips the PR step when the configuration is unchanged. When there are changes, the same report appears in the draft PR for review.
