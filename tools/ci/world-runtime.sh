#!/usr/bin/env bash
set -euo pipefail

# Refuse to reuse a developer's existing server or world.
mkdir run
mkdir run/plugins
./gradlew -p tools/torture/plugin jar --no-daemon
cp tools/torture/plugin/build/libs/cardboard-torture-plugin-1.0.0.jar run/plugins/
printf 'eula=true\n' > run/eula.txt
cat > run/server.properties <<'PROPERTIES'
server-ip=127.0.0.1
online-mode=false
level-name=world-runtime
level-type=minecraft:flat
generator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}]}
level-seed=263264
difficulty=peaceful
generate-structures=false
pause-when-empty-seconds=0
view-distance=6
simulation-distance=4
PROPERTIES

start_server() {
    log="world-runtime-$1.log"
    mkfifo "run/input-$1"
    exec 3<>"run/input-$1"
    ./gradlew runServer --no-daemon <&3 > "$log" 2>&1 &
    pid=$!
    await_log 'Done \(' 360
    await_log 'CardboardTorture ready' 30
}
await_log() {
    for ((i=0; i<$2; i++)); do
        if grep -Eq 'ERROR TORTURE_|Mixin apply failed|Encountered an unexpected exception|Error occurred while enabling|No key layers in MapLike' "$log"; then return 1; fi
        if grep -Eq "$1" "$log"; then return 0; fi
        kill -0 "$pid" || return 1
        sleep 1
    done
    echo "Timed out waiting for $1"
    return 1
}
stop_server() {
    printf 'save-all flush\nstop\n' >&3
    wait "$pid"
    exec 3>&-
    grep 'BUILD SUCCESSFUL' "$log"
    if grep -E 'ERROR TORTURE_|Exception stopping|Failed to save' "$log"; then return 1; fi
}
trap 'tail -100 "$log"; printf "stop\n" >&3 || true' ERR
start_server fresh
echo 'cardboardtorture prepare chunks' >&3
await_log 'TORTURE_CHUNK_PREPARE_FINISHED processed=192 generated=[1-9][0-9]* alreadyGenerated=[0-9]+ failures=0' 360
grep 'TORTURE_CHUNK_PREPARE_FINISHED' "$log"
stop_server

start_server restart
echo 'cardboardtorture prepare chunks' >&3
await_log 'already pregenerated \(192 targets\)' 60
echo 'cardboardtorture prepare entity' >&3
await_log 'TORTURE_ENTITY_PREPARE_FINISHED' 60
echo 'cardboardtorture start 180 stability' >&3
await_log 'TORTURE_STARTED' 30
await_log 'TORTURE_FINISHED' 240
grep 'TORTURE_FINISHED' "$log"
python3 - "$log" <<'PY'
import re, sys
with open(sys.argv[1]) as log:
    line = next(line for line in log if "TORTURE_FINISHED" in line)
values = {k:int(v) for k,v in re.findall(r"(\w+)=(\d+)", line)}
if not (values["durationMs"] >= 180000 and values["chunkAttempts"] == values["chunkUnloadVerified"] > 0
        and values["entitySpawned"] == values["entityRemoved"] > 0
        and min(values[k] for k in ("sync", "async", "apiIterations")) > 0
        and all(values[k] == 0 for k in ("failures", "chunkPending", "chunkAborted", "trackedEntities"))):
    raise SystemExit("Incomplete world workload")
PY
stop_server
