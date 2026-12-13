# Cardboard for Minecraft Java 26.4

The `ver/26.4` branch starts at the [26.3.0 release](https://github.com/slyphmp4/Cardboard/commit/944000d2a13f1decccb55817484567f9d0dcc230).
The current artifact is **26.4.0**. Test it on a separate server.

| Component | Pinned target |
| --- | --- |
| Java / Gradle / Loom | 25 / 9.8.1 / 1.19.7 |
| Minecraft / Fabric Loader | 26.4 / 0.20.1 |
| Fabric API | 0.169.3+26.4 |
| Paper API / separate Paper reference | 26.4.build.64-alpha / 26.4 build 64 |
| Embedded iCommon | 26.2 binary with the Level mixin rebuilt for 26.4 from the included CC0 source |

Build with `./gradlew clean build --no-daemon`. Install the canonical
`build/libs/Cardboard-26.4.0.jar` alongside Fabric API in `mods/`.
Place Bukkit plugins in `plugins/`. Keep the nested iCommon inside the mod.
Check the full commit and the SHA-256 printed in the build job before comparing
two test reports. Different commits can produce different bytes even if the
version string stays the same.

## What the tests exercise

The [main workflow](../.github/workflows/ci.yml) and the separate startup
check run on disposable instances. Read the jobs for the commit being tested
to determine which checks passed.

- The build checks access wideners, compiled mixin targets and injection descriptors.
  Two independent full-history builds must produce identical canonical JARs.
- Direct connections use a real Fabric client with a test driver and no Cardboard.
  The four server profiles are vanilla, Fabric with Fabric API, Cardboard added,
  and Cardboard with an independent content mod and a Bukkit plugin. The last
  profile also installs the content mod on the client. Each server gets a status
  ping, two logins and TAB completion checks. The plugin checks the guest UUID,
  stored data, denied commands and command updates after granting and revoking a permission.
- Integrated and LAN runs cover two worlds, real clients, command parsing,
  configuration dialogs, disconnect, reconfiguration, PvP and potion use.
  A separate dedicated run uses LuckPerms. The direct offline-mode test servers
  bind to loopback and whitelist their test account. Never expose those settings publicly.
- The Paper server is a separate reference for public API behavior. Fabric-only
  checks use native and Bukkit observers on the same entities. The conversion
  probe drives the native conversion method directly. It does not time the
  entire powder-snow or underwater AI countdown.
- Disposable world tests exercise item components, mod content, winter blocks,
  projectiles, jukebox inventories, structures, raids and restart behavior.
  The migration job builds the original 26.3 commit, saves a fixture world and
  copies it into 26.4. It checks old data and newly generated chunks, then
  verifies a restart. A separate copy of the complete original directory is
  booted with 26.3 to check rollback. The original snapshot stays unchanged.
- Stock and [Lithium plus C2ME](../tools/ci/port263-mods.lock.json) jobs use
  the same 1,800-second tick workload and status traffic. The log marker
  `PORT264_TIMINGS` contains MSPT and GC pause percentiles. The [26.3 baseline](../.github/workflows/port-263-baseline.yml)
  uses the same sampler and seed. Hosted runners vary. These runs measure
  status traffic and server tasks, not concurrent player capacity.

## Integration tests on 26.4

The three additional jobs use the same production JAR as the build job,
a non-operator Fabric client and disposable, loopback-only worlds. Each
job checks command completion, two connections, a full server restart and
two more connections. The [pinned downloads](../tools/ci/release-stack.lock.json)
include checksums. The test plugin stays outside the production JAR.

| Environment | What the job checks |
| --- | --- |
| Velocity 4.3.2-SNAPSHOT build 59 | Legacy forwarding, a rejected pre-login, guest identity, disconnects, inventory and levels across a proxy and backend restart |
| Carpet 26.4+v261209 | Cancelled and silent deaths, selective item retention, custom and suppressed XP drops, respawn and both keepInventory settings |
| Clover plugins | Chat delivery, grave contents before and after restart, item and XP recovery and a second collection attempt |

The Clover job includes CloverChat 1.11.0, CloverBadges 1.14.4, CloverReports
1.4.0, CloverRep 1.8.1, CloverGraves 2.2.0, UltraPermissions 5.6.20,
PlaceholderAPI 2.12.3 and [TAB 6.2.2-SNAPSHOT build 2215](https://github.com/NEZNAMY/TAB/actions/runs/48843221109).
TAB 6.2.1 rejects this server version. The build 2215 archive expires on
GitHub on 11 March 2027. Update the checksum and rerun the matrix when
switching to a new TAB build. CloverGraves still reports its 26.3 target.
The grave test calls the plugin's interaction method with a real player.
It does not simulate a mouse click.

The proxy test uses legacy forwarding on private loopback sockets. Do not
expose an offline backend to the internet. This test does not cover modern
Velocity forwarding, PROXY protocol, a public proxy route or authentication
against Mojang. Terralith and Proxy Protocol Support are outside this matrix.

## Before deployment

1. Stop the old instance and snapshot the whole server, including world data,
   plugin databases, configuration, datapacks and matching binaries. Verify a
   restore in isolation. Keep external databases separate during testing.
2. On a private copy, verify 26.4 support for every required dependency,
   especially world generation packs. Inspect old builds, fresh cold-biome
   chunks, farms, permissions, chat, grave recovery and protection logs.
3. Test the actual proxy and public route with the intended client. Check
   forwarding, identity, login rejection, reconnection, command permissions,
   inventory and XP across a restart. CI loopback cannot validate that route.
4. Deploy only the exact binary that passed the checks. To roll back, restore
   the complete old snapshot and its binaries. Do not start 26.3 on upgraded
   data. Repeat the matrix for any later Minecraft or Paper target.
